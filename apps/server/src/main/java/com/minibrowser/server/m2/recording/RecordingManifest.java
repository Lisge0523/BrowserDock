package com.minibrowser.server.m2.recording;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 录像时间轴清单。**结构由契约定死**（{@code Recording} schema 的 description，2026-12-08 定稿）：
 *
 * <pre>
 *   { "version": 1, "startedAt": 1733800000000, "durationMs": 12345,
 *     "frames": [ { "offsetMs": 0, "frameKey": "recf-s-1-000000000.jpg" }, ... ] }
 * </pre>
 *
 * <p>几条不能改的约束（写在契约里，也写在 {@code RecordingTest} 里）：
 * <ul>
 *   <li>{@code version} 当前恒为 1；解析方遇到不认识的版本应视为"不可回放"，不许猜。</li>
 *   <li>{@code offsetMs} 非负、单条录像内**严格递增**、不超过 {@code durationMs}。</li>
 *   <li>{@code frameCount} 恒等于 {@code frames.length}；不一致以 frames 为准（那是 M2 缺陷）。</li>
 *   <li>空清单合法：0 帧也可以是 READY。</li>
 *   <li>**不含 eventSeq**：M2 不感知 C3 的 run 与事件序号，加进来就是错误的所有权。</li>
 * </ul>
 *
 * <p>{@code startedAt / durationMs} 与 {@code Recording} 同名字段**同源**：同一次计算、
 * 同一个对象里写出去，绝不各自重算。否则清单脱离 API 之后，那两个数就解释不了
 * 自己的 offsetMs 是从哪儿算起的。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RecordingManifest(int version, long startedAt, long durationMs, List<Frame> frames) {

    /** 一期唯一合法的版本号。 */
    public static final int VERSION = 1;

    public RecordingManifest {
        // 只做"能修就修"的兜底：null 列表会让序列化出 "frames": null，而契约说 frames 是数组。
        // 不在这里校验递增性——那是产出方的责任，写清单时序列化一个坏时间轴，
        // 比在读取方静默排序更能让人发现问题。
        frames = frames == null ? List.of() : List.copyOf(frames);
    }

    public static RecordingManifest of(long startedAt, long durationMs, List<Frame> frames) {
        return new RecordingManifest(VERSION, startedAt, durationMs, frames);
    }

    /** 一帧：偏移 + 对象 key。字段名就是契约里的字段名，不做二次翻译。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Frame(long offsetMs, String frameKey) {
    }
}
