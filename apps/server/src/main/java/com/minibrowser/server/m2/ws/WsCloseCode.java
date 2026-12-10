package com.minibrowser.server.m2.ws;

/**
 * 握手/连接的关闭码。**值全部来自契约 {@code ws/v0.1.md} §2.4，不许在这里现编。**
 *
 * <p>为什么握手失败不用 HTTP 状态码表达：握手阶段还没有 WS 通道，发不出 {@code error} 文本帧，
 * 浏览器能看到的只有 close code。更关键的是——**在握手阶段拒绝（HTTP 401）在浏览器里表现为
 * {@code onclose(code=1006)}，和"网络断了"完全一样**，前端那套"只有 4401 才自动重试"
 * 的逻辑就永远不会触发。所以本实现刻意**先完成升级、再立刻 close**：多花一个 socket 的时间，
 * 换来一个前端能按契约分支的码。
 */
public final class WsCloseCode {

    private WsCloseCode() {
    }

    /** 正常关闭：会话已进入 STOPPED / FAILED。**客户端不要重连**，按终态处理。 */
    public static final int NORMAL = 1000;

    /** ticket 缺失 / 过期 / 已被用过。**唯一该自动重试的码**——换一张票再连。 */
    public static final int TICKET_INVALID = 4401;

    /** 会话不属于这张票绑定的 projectId。**不要重连**：属于越权，重试只会一直 4403。 */
    public static final int PROJECT_MISMATCH = 4403;

    /** 会话不存在，或已被空闲回收。**不要重连**，重建会话。 */
    public static final int SESSION_GONE = 4404;

    /** 该会话的 WS 连接数超过 8。退避 2s / 4s / 8s 后重连。 */
    public static final int TOO_MANY_CONNECTIONS = 4429;

    /** 服务端内部错误。退避后重连；连着两次就当作会话不可用。 */
    public static final int INTERNAL = 1011;
}
