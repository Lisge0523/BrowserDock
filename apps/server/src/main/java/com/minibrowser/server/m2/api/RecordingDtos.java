package com.minibrowser.server.m2.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * C4 录像查询的出入参。
 *
 * <p>{@code Recording} 本身不在这里——它同时是 {@code SessionResponse} 的嵌套字段，
 * 所以留在 {@link SessionDtos} 里，只此一份。这里只放"只有分页接口才用得到"的两个结构。
 *
 * <p>为什么 {@code items} 里不再嵌一层 {@code frameCount} 之类的东西：契约
 * {@code RecordingFramesPage} 就三个字段（items / nextAfterOffsetMs / hasMore），
 * 多给一个字段不会让人感激，只会让生成出来的 TS 类型和别的语言版本对不上。
 */
public final class RecordingDtos {

    private RecordingDtos() {
    }

    /**
     * 一页回放帧。
     *
     * <p>{@code nextAfterOffsetMs} 用 {@code Optional}-风格的语义表达：**没有下一页就整个字段消失**，
     * 不是给 0、也不是给 null。契约原话"hasMore=false 时省略（不给 null、不给 0）"——
     * 给 0 会让调用方以为还有下一页（因为第一帧的 offsetMs 就是 0），于是死循环翻页。
     * 实现方式就是 {@code @JsonInclude(NON_NULL)} + 该字段置 null。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FramesPage(List<Frame> items, Long nextAfterOffsetMs, boolean hasMore) {
    }

    /** 一帧的对外形状：偏移 + 对象 key + 预签名直链。 */
    public record Frame(long offsetMs, String frameKey, String url) {
    }
}
