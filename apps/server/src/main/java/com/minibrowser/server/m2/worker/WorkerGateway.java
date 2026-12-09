package com.minibrowser.server.m2.worker;

import java.util.List;

/**
 * server 与 browser-worker 之间的唯一通道。
 *
 * <p>为什么抽一个接口：D5 阶段 worker 只有内存骨架，Week2 要换成真 Playwright 实现。
 * 如果 Service 里直接 {@code RestTemplate.postForObject(...)}，换实现那天要改 Service，
 * 而 Service 里有状态机——改状态机是这套代码里最贵的操作。接口把"怎么调"隔离出去，
 * 状态机不知道对面是 HTTP 还是进程内调用。
 *
 * <p>约定：本接口的实现**不许吞异常**。worker 挂了要抛 {@link WorkerUnavailableException}，
 * 让 Service 决定是转 503 还是把会话标 FAILED——那是业务判断，不是连接层能决定的。
 */
public interface WorkerGateway {

    /**
     * 起一个浏览器进程并返回 worker 标识。
     *
     * @param sessionId 会话 id，worker 用它做自己的 key，必须全局唯一
     * @param width     视口宽（CSS 像素）
     * @param height    视口高（CSS 像素）
     */
    WorkerHandle start(String sessionId, int width, int height);

    /** 关掉浏览器进程。幂等：会话已经不在 worker 上时不得抛错。 */
    void stop(String sessionId);

    /** worker 上这个会话是否还活着。用于"server 认为 READY 但 worker 已经没了"的核对。 */
    boolean isAlive(String sessionId);

    /**
     * 取一次观察：可交互节点表 + 一张 JPEG。
     *
     * <p>为什么把截图塞进同一个调用，而不是复用已有的"单独取图"通道：
     * 分两次取，两次之间页面可能已经跳转，交出去的就是「图是 A 页、节点是 B 页」。
     * 调用方照着图点下去会点到 B 页的坐标，而日志上看不出任何异常。
     *
     * <p>截图**可能为 null**（页面 hidden、渲染超时）。契约里 screenshot 本来就是可空字段，
     * 不能因为没截到图就让整次观察失败。
     */
    Capture capture(String sessionId, int quality, int maxNodes);

    record WorkerHandle(String workerId, String baseUrl) {
    }

    record Bounds(int x, int y, int width, int height) {
    }

    record Node(int ref, String role, String name, String value, String htmlTag,
                Bounds bounds, boolean enabled, boolean focused, boolean inViewport) {
    }

    /**
     * @param jpeg      截图字节，null 表示这张没截到
     * @param shotWidth 截图的 CSS 像素宽，与 viewportWidth 一致（一期不做整页截图）
     */
    record Capture(String url, String title, int viewportWidth, int viewportHeight,
                   List<Node> nodes, int nodeTotal, boolean truncated,
                   byte[] jpeg, int shotWidth, int shotHeight) {
    }

    class WorkerUnavailableException extends RuntimeException {
        public WorkerUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }

        public WorkerUnavailableException(String message) {
            super(message);
        }
    }
}
