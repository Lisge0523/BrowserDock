package com.minibrowser.server.m2.api;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * C4 {@code POST /sessions/{sessionId}/snapshots} 的出入参。
 *
 * <p>**为什么这个接口要单独存在，而不是"观察时顺手存一张"**：临时截图 24 小时就清理，
 * 而证据帧要永久保留（失败复盘、验收举证都靠它）。两者的生命周期差两个数量级，
 * 混在一起的结果只有一个——要么 MinIO 被每步截图灌满，要么该留的证据被回收掉。
 * 所以存证必须是**调用方显式要求**的动作：M3 只在自己认为"这一步值得留证"时调它。
 */
public final class SnapshotDtos {

    private SnapshotDtos() {
    }

    /**
     * 契约 {@code SnapshotRequest}。两个字段都可空——不传就是"存一张，不留标签"。
     *
     * @param label 用途标签，如 {@code step-7} / {@code failure}。M2 只把它拼进 key，
     *              不解释含义，也不因为标签重复而覆盖（每次都是新对象）
     * @param step  对应 M3 的步骤号，同样只用于命名
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SnapshotRequest(String label, Integer step) {
    }

    /**
     * 契约 {@code SnapshotRef}。{@code key / url / capturedAt} 三个必填，所以
     * {@code capturedAt} 用 {@code long}。
     *
     * <p>{@code url} 是预签名地址（当前实现 5 分钟有效），{@code key} 才是永久的东西——
     * 写进 C3 事件轨迹的必须是 key。这里把 url 一起给，是为了让调用方**当场**就能看图，
     * 不必再拼一次地址。
     *
     * <p><b>后加的 {@code sizeBytes / width / height} 是可空的增量字段</b>：M3 的
     * {@code RunArtifact} 契约要求 {@code sizeBytes}（且 {@code width/height} 可选），
     * 而 v0.1 的这块只给了 key/url/capturedAt，M3 只能写 0 和 null，产物列表因此永远显示
     * "0 字节 / 尺寸未知"。字节数本来就在 M2 手里（{@code jpeg.length}），宽高只在 JPEG 的
     * SOF 段里，都是顺手就有的信息，缺了纯属没往下传。
     *
     * <p>用包装类型并标 {@code NON_NULL} 而不是给 0：{@code width=0} 会被前端当真渲染成
     * 0 宽，{@code null} 才是"未知"。老调用方不认识这三个字段也不受影响（多字段忽略）。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SnapshotRef(String key, String url, long capturedAt,
                              Long sizeBytes, Integer width, Integer height) {
    }
}
