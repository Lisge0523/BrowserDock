package com.minibrowser.server.m2.api;

/**
 * {@code POST /sessions/{id}/ws-ticket} 的响应，对应 OpenAPI {@code WsTicket}。
 *
 * <p>三个字段全必填，且**没有一个是废话**：
 * <ul>
 *   <li>{@code ticket}：一次性票据，握手时放查询串。用过即废，重连必须重新换。</li>
 *   <li>{@code wsUrl}：帧通道的绝对地址，**不含 ticket**。客户端自己拼
 *       {@code ?ticket=...}——契约里 {@code TakeoverResponse.frameWsUrl} 的描述就是
 *       "相对路径 /ws/sessions/{id}/frames"，两处说的是同一个东西：地址是地址、票是票。
 *       把它们粘在一起返回，会诱导调用方把带票的 URL 写进日志或分享出去。</li>
 *   <li>{@code expiresInSeconds}：从**签发**算，不是从握手算。长连接跨过这个时间没问题。</li>
 * </ul>
 */
public final class WsTicketDtos {

    private WsTicketDtos() {
    }

    public record WsTicket(String ticket, String wsUrl, int expiresInSeconds) {
    }
}
