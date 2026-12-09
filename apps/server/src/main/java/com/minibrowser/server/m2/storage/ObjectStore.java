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

    /** 生成一个短期可读地址。有效期由实现配置决定，契约承诺 5 分钟。 */
    String url(String key);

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
}
