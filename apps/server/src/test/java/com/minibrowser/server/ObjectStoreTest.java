package com.minibrowser.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.minibrowser.server.m2.storage.LocalFileObjectStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 守住对象存储的"地址即凭证"这一条。
 *
 * <p>为什么这几个用例值钱：这些行为在浏览器里**看不出来**——签名错了、过期了、
 * key 带 {@code ../} 了，页面上都只是一张裂图或一个 403，没人会去翻日志。
 * 而这几个判断是本项目唯一一处"不靠 JWT、不靠 X-Project-Id"的授权，
 * 写松了一行正则就等于把所有人的截图挂在公网上。
 *
 * <p>不用 {@code @SpringBootTest}：这里没有容器、没有数据库，纯对象行为，
 * 起整个上下文只会把一个 5 毫秒的用例拖成 5 秒。
 */
class ObjectStoreTest {

    private static LocalFileObjectStore store(Path root) {
        return new LocalFileObjectStore(root.toString(), "http://localhost:8080/api", 300, "test-secret");
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("存进去能读回来，key 是单段且不含斜杠")
    void putThenRead(@TempDir Path root) {
        LocalFileObjectStore s = store(root);
        String key = s.put("obs/s-1", bytes("jpeg-bytes"), "image/jpeg");

        assertThat(key).startsWith("obs-s-1-").endsWith(".jpg");
        // 这条断言是契约级的：路径写成 /media/{key}，一个 path 变量只吃一段，
        // key 里一旦出现斜杠，MediaController 那边就永远 404。
        assertThat(key).doesNotContain("/");
        assertThat(s.read(key)).isEqualTo(bytes("jpeg-bytes"));
        assertThat(s.contentType(key)).isEqualTo("image/jpeg");
    }

    @Test
    @DisplayName("签名正确且未过期时放行")
    void verifyOk(@TempDir Path root) {
        LocalFileObjectStore s = store(root);
        String key = s.put("obs", bytes("x"), "image/jpeg");
        String url = s.url(key);

        long exp = Long.parseLong(url.substring(url.indexOf("exp=") + 4, url.indexOf("&sig=")));
        String sig = url.substring(url.indexOf("sig=") + 4);
        assertThat(s.verify(key, exp, sig)).isTrue();
    }

    @Test
    @DisplayName("改 key / 改 exp / 改 sig 都验不过")
    void verifyRejectsTamper(@TempDir Path root) {
        LocalFileObjectStore s = store(root);
        String key = s.put("obs", bytes("x"), "image/jpeg");
        String url = s.url(key);
        long exp = Long.parseLong(url.substring(url.indexOf("exp=") + 4, url.indexOf("&sig=")));
        String sig = url.substring(url.indexOf("sig=") + 4);

        assertThat(s.verify(key + "x", exp, sig)).as("换 key 必须失效").isFalse();
        assertThat(s.verify(key, exp + 1, sig)).as("改过期时间必须失效").isFalse();
        assertThat(s.verify(key, exp, sig.substring(0, sig.length() - 1)))
                .as("签名少一位必须失效").isFalse();
        assertThat(s.verify(key, exp, "")).isFalse();
    }

    @Test
    @DisplayName("签名对但时间已过的地址也要拒绝")
    void verifyRejectsExpired(@TempDir Path root) {
        String key = "obs-x.jpg";

        // 用 TTL = -1 造一条"签名完全正确、但 exp 已经过去"的地址。
        // 这是最容易漏的一种：只校验签名不校验时间，图就变成永久可读，
        // 而任何测试都不会报错——因为签名确实是好的。
        LocalFileObjectStore expiredStore =
                new LocalFileObjectStore(root.toString(), "http://localhost:8080/api", -1, "test-secret");
        String url = expiredStore.url(key);
        long exp = Long.parseLong(url.substring(url.indexOf("exp=") + 4, url.indexOf("&sig=")));
        String sig = url.substring(url.indexOf("sig=") + 4);

        assertThat(exp).isLessThan(Instant.now().getEpochSecond());

        // 换一个 TTL 正常的 store（同一个 secret）来验：签名公式与 TTL 无关，
        // 它照样返回 false，说明拦下它的是时间，不是签名。
        assertThat(store(root).verify(key, exp, sig)).isFalse();
    }

    @Test
    @DisplayName("路径穿越的 key 读不出来")
    void readRejectsTraversal(@TempDir Path root) {
        LocalFileObjectStore s = store(root);
        assertThat(s.read("../../etc/passwd")).isNull();
        assertThat(s.read("obs/../../x.jpg")).isNull();
        assertThat(s.read("a/../../b")).isNull();
    }
}
