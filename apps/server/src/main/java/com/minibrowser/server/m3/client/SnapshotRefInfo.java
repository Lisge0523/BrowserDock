package com.minibrowser.server.m3.client;

/**
 * 会话快照引用（M2 {@code SnapshotRef}）。
 *
 * <p>key/url/capturedAt 是 v0.1 契约的必填三项；sizeBytes/width/height 是 2026-12-29 起
 * 契约加的可空增量字段。M2 读不出 JPEG 尺寸时整个字段不下发，这里就收到 null ——
 * 调用方遇到 null 必须跳过、不许当 0 用（0 字节 / 0 宽会被前端当真渲染）。</p>
 *
 * @param key        对象存储 key
 * @param url        带签名的访问地址（短期有效）
 * @param capturedAt 截图采集时间（epoch 毫秒）
 * @param sizeBytes  JPEG 字节数，未知为 null
 * @param width      像素宽，未知为 null
 * @param height     像素高，未知为 null
 */
public record SnapshotRefInfo(String key, String url, long capturedAt,
                              Long sizeBytes, Integer width, Integer height) {

    /**
     * 只关心地址、不关心元数据的旧调用口径（测试桩、非存证路径）。
     * 元数据一律置 null，落库时表现为「未知」，不是「0」。
     */
    public SnapshotRefInfo(String key, String url, long capturedAt) {
        this(key, url, capturedAt, null, null, null);
    }
}
