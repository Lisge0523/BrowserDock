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
     * 契约 {@code SnapshotRef}。三个字段全必填，所以 {@code capturedAt} 用 {@code long}。
     *
     * <p>{@code url} 是预签名地址（当前实现 5 分钟有效），{@code key} 才是永久的东西——
     * 写进 C3 事件轨迹的必须是 key。这里把 url 一起给，是为了让调用方**当场**就能看图，
     * 不必再拼一次地址。
     */
    public record SnapshotRef(String key, String url, long capturedAt) {
    }
}
