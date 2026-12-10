package com.minibrowser.server.m2.recording;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一个正在录的会话在**内存里**的全部状态：时间轴零点、采样间隔、上一帧落在第几毫秒。
 *
 * <p><b>它不存帧列表</b>。帧列表的唯一真源是对象存储本身（key 里带 offsetMs，
 * 见 {@link RecordingKeys}）。这里只留两个数：{@code frameCount}（给
 * {@code Recording.frameCount} 的"RECORDING 期间实时递增"用）和 {@code lastOffsetMs}
 * （保证严格递增）。内存里的列表迟早会和磁盘分叉，而分叉之后没有人能判断该信哪个。
 *
 * <p><b>帧偏移在"拍之前"就定下来</b>（{@link #reserveOffset}），不是在截图返回之后。
 * 一张截图要 50~200ms，如果按返回时刻算偏移，帧的内容和它标称的时刻就差了这么多——
 * 回放时表现为"事件说点了按钮，画面还是点击前的样子"，而且差值随机，看起来像录像坏了。
 */
public final class RecordingRecorder {

    private final String sessionId;
    private final String projectId;
    private final Instant startedAt;
    private final long intervalMs;

    /** 同一会话同一时刻只允许一次取图在跑，否则慢下来的 worker 会被请求堆死。 */
    private final AtomicBoolean capturing = new AtomicBoolean(false);

    private volatile boolean active = true;

    /** 已落盘的帧数。重启后由列目录重建，不是从 0 开始。 */
    private int frameCount;

    /** 上一帧的偏移。严格递增的保证在这里，初值 -1 表示"还没有帧"。 */
    private long lastOffsetMs = -1;

    public RecordingRecorder(String sessionId, String projectId, Instant startedAt, int fps) {
        this.sessionId = sessionId;
        this.projectId = projectId;
        this.startedAt = startedAt;
        // fps 的下界由契约兜（2~10），这里再兜一次是因为 intervalMs 要用来做除法：
        // 传 0 进来会直接 ArithmeticException，而那条异常会以"录像功能坏了"的形式出现。
        this.intervalMs = 1000L / Math.max(1, Math.min(10, fps));
    }

    public String sessionId() {
        return sessionId;
    }

    public String projectId() {
        return projectId;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public long startedAtMillis() {
        return startedAt.toEpochMilli();
    }

    public long intervalMs() {
        return intervalMs;
    }

    public boolean isActive() {
        return active;
    }

    /** 停止接新帧。已经在拍的那一张会走完，写完前会再判一次 {@link #isActive()}。 */
    public void deactivate() {
        active = false;
    }

    /**
     * 这一拍该不该去取图。
     *
     * <p>用"距上一帧的偏移"而不是"距上一次 tick"来判：tick 只是心跳，真正决定帧率的是
     * 这个间隔。用 tick 判会让实际帧率随 tick 频率漂移——tick 配 100ms、fps 配 2 时，
     * 就会变成"每 5 个 tick 拍一张"，而第 5 个 tick 的相位抖动全落在帧间隔上。
     */
    public boolean due(long nowMillis) {
        long elapsed = nowMillis - startedAtMillis();
        if (elapsed < intervalMs) {
            return false;
        }
        return lastOffsetMs < 0 || elapsed - lastOffsetMs >= intervalMs;
    }

    /** 抢占本会话的取图权。抢不到说明上一张还在拍，这一拍直接跳过（不排队）。 */
    public boolean tryBeginCapture() {
        return active && capturing.compareAndSet(false, true);
    }

    public void endCapture() {
        capturing.set(false);
    }

    /**
     * 定下这一帧的偏移。
     *
     * <p>{@code max(now - startedAt, lastOffset + 1)} 里的 {@code +1} 是给系统时钟的：
     * NTP 校时、手动改时间都会让 {@code now} 往回跳，而契约要求偏移**严格递增**。
     * 真跳了的话，宁可让两帧差 1ms（画面几乎一样），也不要写一个倒着走的时间轴——
     * 前端按 offsetMs 二分查找会直接错位。
     */
    public synchronized long reserveOffset(long capturedAtMillis) {
        long candidate = Math.max(0, capturedAtMillis - startedAtMillis());
        lastOffsetMs = Math.max(candidate, lastOffsetMs + 1);
        return lastOffsetMs;
    }

    /** 一帧真写进对象存储了。只加计数，不记列表。 */
    public synchronized void commit() {
        frameCount++;
    }

    public synchronized int frameCount() {
        return frameCount;
    }

    public boolean hasFrames() {
        return frameCount > 0;
    }

    /** 重启后从已有的对象恢复计数与最后一帧的偏移，让时间轴接着往下走。 */
    public synchronized void restore(int existingFrames, long maxOffsetMs) {
        this.frameCount = Math.max(0, existingFrames);
        this.lastOffsetMs = Math.max(this.lastOffsetMs, maxOffsetMs);
    }
}
