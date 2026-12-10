package com.minibrowser.server.m2.storage;

/**
 * 存二进制对象、给一个短期可读地址。
 *
 * <p>**为什么要抽这层**：契约里 {@code Screenshot.key} 和 {@code Screenshot.url} 都是必填，
 * 也就是说"M2 必须把图存到某处并给出一个能读的地址"。一期 MinIO 拉不下来（镜像源都拒了），
 * 但不能因为基础设施没到位就把契约改了——那会让 M3/M4 的客户端代码白写一遍。
 * 接口不变、实现换成写本地文件，契约一个字都不用动。
 *
 * <p>Week2 镜像能拉了，加一个 {@code MinioObjectStore} 实现类即可；调用方（SessionService）
 * 只认这个接口，不需要知道图落在了磁盘还是桶里。{@code url} 的语义也跟着实现走：
 * 本地实现给的是「服务端自己签发的带签名链接」，MinIO 实现给的是「预签名直连」，
 * 对调用方完全一样——都是 5 分钟有效、过期要重新取。
 */
public interface ObjectStore {

    /**
     * 存一段字节，返回对象 key。
     *
     * @param prefix      key 的前缀目录，如 {@code obs/<sessionId>}；由调用方决定怎么组织
     * @param data        字节
     * @param contentType MIME，本地实现用它推断落盘扩展名与回读时的 Content-Type
     */
    String put(String prefix, byte[] data, String contentType);

    /**
     * 用**指定的 key** 存对象，不追加随机后缀。已存在则覆盖。
     *
     * <p>为什么 {@link #put} 不够：录像帧的 key 里写着它的时间轴偏移
     * （{@code recf-<sid>-000012345.jpg}），清单的 key 是固定的 {@code rec-<sid>-manifest.json}。
     * 这两者都不能带随机后缀——清单要能原地重写，帧的 key 要能被反解出 offsetMs，
     * 否则"录到的帧"和"时间轴"就成了两份互相对不上的数据。
     *
     * <p>调用方自己保证 key 的唯一性；同一个 key 重复写等于覆盖，这对清单是想要的行为。
     */
    String putAt(String key, byte[] data, String contentType);

    /** 生成一个短期可读地址。有效期由实现配置决定，契约承诺 5 分钟。 */
    String url(String key);

    /**
     * 生成一个**指定有效期**的可读地址。
     *
     * <p>为录像而加：契约里截图的地址是 5 分钟（{@code Screenshot.url}），
     * 而录像清单与帧的地址是 1 小时（{@code m2.recording.presign-ttl}）。同一个签名公式、
     * 只是 {@code exp} 不同——所以是同一个方法带一个参数，而不是两套签名实现。
     */
    String url(String key, long ttlSeconds);

    /**
     * 列出以 {@code prefix} 开头的 key，按字典序返回。
     *
     * <p>这是"对象存储即真源"的兑现方式：录像清单在会话结束时由**列目录**重算，
     * 而不是靠进程内存里那份列表。进程重启、清单写到一半断电，都不会让已落盘的帧
     * 变成无主数据——帧的 key 里带着 offsetMs，列出来就能重建时间轴。
     *
     * <p>找不到东西返回空列表，不返回 null、不抛异常。
     */
    java.util.List<String> list(String prefix);

    /**
     * 按 key 读回字节。key 不存在或已过期清理掉时返回 {@code null}。
     *
     * <p>这里**不看签名**：签名校验在 Controller 层做，读盘只管读。
     * 把两件事混在一个方法里，会让人以为"能读就等于有权限"。
     */
    byte[] read(String key);

    /** 校验签名是否匹配、是否过期。任何非法输入一律返回 false，不抛异常。 */
    boolean verify(String key, long expiresAt, String signature);

    /** 回读时用的 Content-Type。key 不存在时返回 {@code application/octet-stream}。 */
    String contentType(String key);

    /**
     * {@link #url} 给出的地址还有多少秒过期。
     *
     * <p>契约里 {@code Screenshot.expiresInSeconds} 是个可选字段，但给了它，
     * 客户端就能在过期前主动刷新，而不是等着 <img> 裂图再回来问。
     * 这个值必须和实现真正用的 TTL 同源——写死一个 300 而实现配了 60，
     * 客户端会以为还能用 5 分钟，实际早就 403 了。
     */
    int urlTtlSeconds();

    /**
     * 删掉比 {@code maxAge} 更老的对象，返回删掉几个。
     *
     * <p>**这个方法是对契约的兑现，不是可选的运维福利**：{@code Screenshot.key} 的
     * description 写着「24h 生命周期」，{@code /media/{key}} 的 404 也写着「已过 24h
     * 生命周期被清理」。契约承诺了回收，代码里就必须真有人回收，否则那些字是假的——
     * 而 M3 的事件轨迹里存的正是 key，他们会按"24 小时后查不到"来设计回查逻辑。
     *
     * <p>约定三条：
     * <ul>
     *   <li>**幂等**：没有可删的返回 0，不抛异常。</li>
     *   <li>**不因为单个文件删不掉就中断**——记日志继续，下次再删。</li>
     *   <li>**不做同步阻塞的长任务**：调用方是定时任务，但实现里不要开大事务、不要锁全表。</li>
     * </ul>
     *
     * @param keepKeyPrefixes 永不删除的 key 前缀。存证帧（C4 {@code /snapshots}）走这条豁免，
     *                        因为契约对它写的是「永久保留」而不是「24h 生命周期」。
     *                        前缀匹配按 key 的字面开头算——key 是单段的，所以"前缀"就是
     *                        {@code snap-} 这样的字符串开头。
     */
    int cleanupOlderThan(java.time.Duration maxAge, java.util.Set<String> keepKeyPrefixes);

    /**
     * 只删临时对象的便捷重载（不保留任何前缀）。
     *
     * <p>测试与"我就是想清空"的场景用它；生产路径必须用带 {@code keepKeyPrefixes} 的那个，
     * 否则存证帧（C4 {@code /snapshots}）会被当成过期截图删掉——而契约里它写的是
     * 「证据帧永久保留」。这个区别不是可选的：删掉之后没有任何代码会报错，
     * 只有等到有人点开一份历史运行的证据才发现图没了。
     */
    default int cleanupOlderThan(java.time.Duration maxAge) {
        return cleanupOlderThan(maxAge, java.util.Set.of());
    }
}
