package com.minibrowser.server.m2.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 一条已建立的画面订阅连接。
 *
 * <p>这个类存在的唯一理由是：**{@code WebSocketSession} 的 {@code sendMessage} 不是线程安全的**，
 * 而本服务会从三个地方同时往同一条连接写——心跳线程（{@code ping}）、帧泵线程（二进制帧）、
 * 状态变更（{@code control} / {@code status} 帧，可能来自任意 HTTP 请求线程）。
 * 不加锁的后果不是"帧乱序"，而是 Tomcat 的 `WsRemoteEndpoint` 在并发写时抛
 * {@code IllegalStateException: The remote endpoint was in state [TEXT_PARTIAL_WRITING]}，
 * 然后这条连接就废了，而且日志上看不出来是谁写坏的。
 *
 * <p>锁放在**连接**上而不是全局：一条卡住的连接只该拖住它自己（契约 §2.5
 * "一条慢连接不许拖累其他连接"）。
 */
public final class WsConnection {

    private static final Logger log = LoggerFactory.getLogger(WsConnection.class);

    /** 契约 §4 第 2 条：{@code ack} 500ms 未到就算这帧作废，直接发最新一帧。 */
    static final long ACK_TIMEOUT_NANOS = 500_000_000L;

    /** 契约 §4 第 4 条：5 秒一帧都没 ack 就降帧，不主动断开。 */
    static final long DEGRADE_AFTER_NANOS = 5_000_000_000L;

    /**
     * 降帧后的 fps（契约 §4 第 4 条写死的 5，不是可调值）。
     *
     * <p><b>降了就降了，不会自己升回去</b>——恢复要重连。契约没给"什么条件算恢复"，
     * 凭空造一个（比如"连续 10 帧 ack 就升回"）会让降帧在网络抖动时来回抖：
     * 升回去 → 又丢 5 秒 → 再降，客户端看到的画质在 5 和 10 之间反复横跳，
     * 比稳定地慢着更难受。要改这条得先改契约。
     */
    static final int DEGRADED_FPS = 5;

    private final WebSocketSession ws;
    private final String sessionId;
    private final String projectId;
    private final String connectionId;
    private final Object sendLock = new Object();

    private volatile boolean closed;

    /** 心跳：上次发 ping 的时刻、连续未回 pong 的次数。都不续期空闲计时（契约 §5.3 / §6）。 */
    private volatile long lastPingAtNanos;
    private volatile int missedPongs;

    /** 背压：正在途中的帧号（-1 = 没有在途帧）与它发出去的时刻。 */
    private final AtomicLong inflightFrameId = new AtomicLong(-1L);
    private volatile long inflightSinceNanos;
    private volatile long lastAckAtNanos;
    private volatile boolean degraded;
    private volatile boolean degradeNotified;
    private final AtomicLong droppedFrames = new AtomicLong();

    WsConnection(WebSocketSession ws, String sessionId, String projectId) {
        this.ws = ws;
        this.sessionId = sessionId;
        this.projectId = projectId;
        this.connectionId = ws.getId();
        long now = System.nanoTime();
        this.lastPingAtNanos = now;
        this.lastAckAtNanos = now;
    }

    public String sessionId() {
        return sessionId;
    }

    public String projectId() {
        return projectId;
    }

    public String connectionId() {
        return connectionId;
    }

    public boolean isClosed() {
        return closed || !ws.isOpen();
    }

    /** 发一条文本帧。失败只标记本连接关闭，不往上抛——一条连接坏了不该影响广播给其他人。 */
    public boolean sendText(String json) {
        return deliver(new TextMessage(json));
    }

    /**
     * 发一条二进制帧。{@code payload} 必须已经是"13 字节头 + JPEG"，头部在这里拼
     * 会让"帧格式只有一个真源"这件事多一个副本。
     */
    public boolean sendBinary(ByteBuffer payload) {
        return deliver(new BinaryMessage(payload));
    }

    private boolean deliver(org.springframework.web.socket.WebSocketMessage<?> msg) {
        if (isClosed()) {
            return false;
        }
        synchronized (sendLock) {
            try {
                ws.sendMessage(msg);
                return true;
            } catch (IOException | RuntimeException ex) {
                // 到这一步连接实际上已经不可用了（对端走了、容器回收了）。不 rethrow：
                // 广播的调用方是帧泵和 HTTP 请求线程，它们没有能力处理"某一条连接写失败"，
                // 抛出去只会把一次广播变成一次 500。
                log.debug("M2 WS {} 写入失败，标记关闭: {}", connectionId, ex.toString());
                closed = true;
                return false;
            }
        }
    }

    /** 主动关闭。{@code code} 必须取自 {@link WsCloseCode}。 */
    public void close(int code, String reason) {
        synchronized (sendLock) {
            if (closed) {
                return;
            }
            closed = true;
            try {
                // reason 会被浏览器拿到（CloseEvent.reason），所以写人话、不写堆栈。
                // 长度上限 123 字节（RFC 6455），超了整个 close 帧会被对端判为协议错误。
                ws.close(new CloseStatus(code, truncate(reason, 100)));
            } catch (IOException | RuntimeException ex) {
                log.debug("M2 WS {} 关闭失败: {}", connectionId, ex.toString());
            }
        }
    }

    /**
     * 关掉一条**还没登记进表**的连接。握手被拒时用。
     *
     * <p>为什么单独一个静态方法：握手阶段还没通过校验，连 {@code sessionId} 都不可信，
     * 造一个 {@code WsConnection} 只为了调一次 {@code close}，会让"每条 WsConnection 都对应
     * 一个已授权的会话"这条不变量变成谎话。
     */
    static void closeRaw(WebSocketSession ws, int code, String reason) {
        try {
            ws.close(new CloseStatus(code, truncate(reason, 100)));
        } catch (IOException | RuntimeException ex) {
            log.debug("M2 WS 拒绝握手时关闭失败（对端可能已经走了）: {}", ex.toString());
        }
    }

    // ---- 心跳 ----

    long lastPingAtNanos() {
        return lastPingAtNanos;
    }

    void markPingSent(long nowNanos) {
        this.lastPingAtNanos = nowNanos;
        this.missedPongs++;
    }

    int missedPongs() {
        return missedPongs;
    }

    /** 收到 {@code pong}：清零未回计数。**注意它不续期会话空闲计时**（契约 §5.3 最后一句）。 */
    void markPongReceived() {
        this.missedPongs = 0;
    }

    // ---- 背压 ----

    /** 这条连接现在能不能接一帧。见契约 §4 第 1、2、4 条。 */
    boolean readyForNextFrame(long nowNanos) {
        long inflight = inflightFrameId.get();
        if (inflight >= 0) {
            if (nowNanos - inflightSinceNanos < ACK_TIMEOUT_NANOS) {
                // 在途且还没超时：这条连接此刻塞不进新帧（契约 §4 第 1 条）。
                // 注意这里是**按连接**算的，所以一条慢连接不会让整个会话停帧。
                return false;
            }
            // 500ms 没 ack：这一帧作废。画面要的是"现在"，不是"补播"——
            // 攒着等它 ack 只会让画面越来越滞后，最后彻底追不上（契约 §4 第 2 条）。
            inflightFrameId.set(-1L);
            droppedFrames.incrementAndGet();
            maybeDegrade(nowNanos);
        }
        if (degraded) {
            // 降帧之后按 5fps 限速：只靠"丢弃 + 不缓存"是不够的，那会让一条慢连接仍然
            // 每 500ms 收到一整张 80KB 的图并持续丢——带宽白花，画面也没变好。
            return nowNanos - inflightSinceNanos >= 1_000_000_000L / DEGRADED_FPS;
        }
        return true;
    }

    void markFrameSent(long frameId, long nowNanos) {
        inflightFrameId.set(frameId);
        inflightSinceNanos = nowNanos;
    }

    /**
     * 收到 {@code ack}。**只认在途的那一帧**：ack 一个早就被丢弃的 frameId 不能把在途帧清掉，
     * 否则一条网络乱序的连接会把自己的背压彻底解除，回到"服务端狂发、客户端积压"。
     *
     * @return true 表示 ack 命中在途帧
     */
    boolean markAck(long frameId, long nowNanos) {
        if (inflightFrameId.compareAndSet(frameId, -1L)) {
            lastAckAtNanos = nowNanos;
            return true;
        }
        return false;
    }

    /**
     * 5 秒没有任何 ack 成功过 → 降帧。
     *
     * @return true 表示**本次刚刚**降到 5fps，调用方应当推一条 {@code status} 提示。
     *         返回 false 表示早就降过了（或一直很健康），不重复提示。
     */
    boolean maybeDegrade(long nowNanos) {
        if (degraded) {
            return false;
        }
        if (nowNanos - lastAckAtNanos < DEGRADE_AFTER_NANOS) {
            return false;
        }
        degraded = true;
        return true;
    }

    boolean isDegraded() {
        return degraded;
    }

    /**
     * 取一次"降帧提示"的发送权：**同一条连接只提示一次**。
     *
     * <p>不加这个一次性开关，{@code maybeDegrade} 之后的每一帧都会再推一条 {@code status}，
     * 一条慢连接会把自己的收件箱灌满 status 帧，而这些帧走的还是同一条慢链路——
     * 越提示越慢。
     */
    boolean takeDegradeNotice() {
        if (degraded && !degradeNotified) {
            degradeNotified = true;
            return true;
        }
        return false;
    }

    long droppedFrames() {
        return droppedFrames.get();
    }

    /** 空闲计时用：这条连接上最后一次成功 ack 的时刻。仅供日志/排查。 */
    long lastAckAtNanos() {
        return lastAckAtNanos;
    }

    private static String truncate(String s, int maxBytes) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxBytes ? s : s.substring(0, maxBytes);
    }
}
