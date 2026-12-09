package com.minibrowser.server.m2.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 把对象落到本机磁盘的一期实现。
 *
 * <p>**签名自己签**，不是多此一举：契约里 {@code Screenshot.url} 写的是"预签名 URL，5 分钟有效"。
 * 如果本地实现直接给 {@code /api/objects/obs/s-1/x.jpg} 这种裸路径，任何人拿到 URL 都能永久读，
 * 就变成了"永久公开地址"——和契约承诺的语义相反，而且 Week2 换 MinIO 那天，调用方会发现
 * "怎么突然要过期了"，行为不一致比没有签名更糟。所以这里用 HMAC 复刻了预签名的行为：
 * 地址带 {@code exp} 与 {@code sig}，过期或改 key 都会 403。
 *
 * <p>**key 必须由 M2 生成，不能来自请求**。{@link #read} 会做一次形状校验挡掉 {@code ../}，
 * 但真正的防线是"调用方根本传不进 key"——key 是 {@link #put} 的返回值，只在服务端内部流转。
 *
 * <p><b>已知缺口（Week1 内要补）</b>：契约里 {@code Screenshot.key} 写着「24h 生命周期」，
 * 而这里**没有任何清理逻辑**——文件只增不减。一期会话量小、截图几万张也就几个 GB，
 * 不会立刻出事；但 {@code /media/{key}} 的 404 描述已经承诺了「过 24h 被清理」，
 * 现在这条承诺是假的。补法是一个按 mtime 扫目录的定时任务（或按天分目录整目录删），
 * 在{@code ObjectStore} 上加 {@code cleanupOlderThan(Duration)}，本地实现删文件、
 * MinIO 实现设 lifecycle rule。**在补上之前，不要把 key 当长期证据引用。**
 */
@Component
public class LocalFileObjectStore implements ObjectStore {

    private static final Logger log = LoggerFactory.getLogger(LocalFileObjectStore.class);

    /**
     * key 的合法形状。只允许 {@code [A-Za-z0-9._-]}，**不含斜杠**。
     *
     * <p>把 key 拍平成单段（{@code obs-s-1-<uuid>.jpg}）是有意的：契约里这个对象的读取路径
     * 是 {@code /media/{key}}，一个 path 变量只能吃一段路径。要是 key 里带 {@code /}，
     * 要么把契约写成一个含糊的"后面整段都算 key"，要么让客户端自己对 {@code /} 做转义——
     * 前者生成器支持不好，后者每个客户端都要记得编码。拍平之后两边都省事。
     *
     * <p>同时这也顺手挡掉了路径穿越：{@code ../} 里必然有斜杠和点，正则第一条就过不去。
     * UUID 生成出来的 key 不可能不合法，但 {@link #read} 的入参来自 HTTP 路径，
     * "内部生成的 key 一定干净"这种假设，在有人把 key 拼进 URL 那天就破了。
     */
    private static final Pattern KEY_SHAPE = Pattern.compile("^[A-Za-z0-9._-]+$");

    private final Path root;
    private final String publicBaseUrl;
    private final long urlTtlSeconds;
    private final byte[] secret;

    public LocalFileObjectStore(
            @Value("${app.m2.objectstore.root:./data/objects}") String root,
            @Value("${app.m2.objectstore.public-base-url:http://localhost:8080/api}") String publicBaseUrl,
            @Value("${app.m2.objectstore.url-ttl-seconds:300}") long urlTtlSeconds,
            @Value("${app.m2.objectstore.secret:dev-only-not-for-production}") String secret) {
        this.root = Paths.get(root).toAbsolutePath().normalize();
        this.publicBaseUrl = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
        this.urlTtlSeconds = urlTtlSeconds;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        try {
            Files.createDirectories(this.root);
        } catch (IOException e) {
            // 建不出目录就别装能用了：早点炸比等到第一次截图时炸好查。
            throw new IllegalStateException("对象存储根目录无法创建: " + this.root, e);
        }
        log.info("M2 对象存储使用本地目录 {}，公开前缀 {}", this.root, this.publicBaseUrl);
    }

    @Override
    public String put(String prefix, byte[] data, String contentType) {
        String key = normalizePrefix(prefix) + "-" + UUID.randomUUID() + ext(contentType);
        Path target = resolve(key);
        try {
            Files.write(target, data, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            return key;
        } catch (IOException e) {
            throw new IllegalStateException("写入对象失败: " + key, e);
        }
    }

    @Override
    public String url(String key) {
        long exp = Instant.now().getEpochSecond() + urlTtlSeconds;
        return publicBaseUrl + "/media/" + key + "?exp=" + exp + "&sig=" + sign(key, exp);
    }

    @Override
    public byte[] read(String key) {
        Path target = resolve(key);
        if (target == null) {
            return null;
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public boolean verify(String key, long expiresAt, String signature) {
        if (key == null || signature == null || signature.isEmpty()) {
            return false;
        }
        if (expiresAt < Instant.now().getEpochSecond()) {
            return false;
        }
        byte[] expected = sign(key, expiresAt).getBytes(StandardCharsets.UTF_8);
        byte[] actual = signature.getBytes(StandardCharsets.UTF_8);
        // 定长比较，别用 equals：equals 会在第一个不同字节就返回，
        // 逐字节的耗时差足以让人把签名一位一位试出来。
        return MessageDigest.isEqual(expected, actual);
    }

    @Override
    public String contentType(String key) {
        if (key.endsWith(".jpg") || key.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (key.endsWith(".png")) {
            return "image/png";
        }
        if (key.endsWith(".webm")) {
            return "video/webm";
        }
        return "application/octet-stream";
    }

    @Override
    public int urlTtlSeconds() {
        // 超过 int 上限也没意义：契约里的字段就是 integer，而且谁会要 68 年的有效期。
        return (int) Math.min(Integer.MAX_VALUE, urlTtlSeconds);
    }

    /**
     * key → 绝对路径。形状不合法或解析后逃出 root 时返回 {@code null}。
     *
     * <p>两次校验都要有：正则挡住 {@code ..} 这类明显的东西，{@code startsWith(root)} 挡住正则
     * 没想到的写法（比如将来有人放宽正则）。只剩一道防线的时候，它总会在某次改正则时失效。
     */
    private Path resolve(String key) {
        if (key == null || !KEY_SHAPE.matcher(key).matches()) {
            return null;
        }
        Path p = root.resolve(key).normalize();
        return p.startsWith(root) ? p : null;
    }

    /**
     * 前缀 → key 的安全前缀。斜杠一律换成短横：key 必须单段，理由见 {@link #KEY_SHAPE}。
     */
    private static String normalizePrefix(String prefix) {
        String p = prefix == null ? "misc" : prefix.trim();
        p = p.replaceAll("^/+", "").replaceAll("/+$", "").replace('/', '-');
        if (p.isEmpty()) {
            p = "misc";
        }
        // 前缀也是 M2 自己传的，但同样过一遍形状校验：宁可退化成 misc，
        // 也不要因为某天传进来一个带 .. 的前缀，把文件写到仓库外面去。
        return KEY_SHAPE.matcher(p).matches() ? p : "misc";
    }

    private static String ext(String contentType) {
        if (contentType == null) {
            return "";
        }
        return switch (contentType) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "video/webm" -> ".webm";
            case "application/json" -> ".json";
            default -> "";
        };
    }

    private String sign(String key, long exp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] digest = mac.doFinal((key + "\n" + exp).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("签发对象地址失败", e);
        }
    }
}
