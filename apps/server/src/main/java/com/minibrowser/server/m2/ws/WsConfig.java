package com.minibrowser.server.m2.ws;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * 画面通道的挂载点：{@code /ws/sessions/{sessionId}/frames}。
 *
 * <p><b>为什么是原生 WebSocket 而不是 SockJS/STOMP</b>：帧是裸的 {@code ArrayBuffer}
 * （13 字节头 + JPEG）。SockJS 会在浏览器不支持 WS 时把它降级成 XHR 轮询——一个
 * 80KB 的二进制帧变成长轮询的响应体；STOMP 会在外面再套一层文本帧封装。
 * 两者都白花带宽和一次解析，而契约 §1 写死了"画面走二进制帧，不走 JSON + base64"，
 * 这两条路都做不到。
 *
 * <p><b>为什么路径不在 {@code /api} 下</b>：契约 §2.0 与 {@code TakeoverResponse.frameWsUrl}
 * 的描述都是 {@code /ws/sessions/{id}/frames}。它和 HTTP 接口不是同一套语义——
 * HTTP 面统一在 {@code /api} 下由同一个 {@code ApiExceptionHandler} 兜错，
 * 而 WS 的错误表达是 close code 和 {@code error} 文本帧，两套东西混在一个前缀下，
 * 只会让人以为"WS 也返回 problem+json"。
 *
 * <p><b>为什么 {@code setAllowedOrigins("*")}</b>：这个通道的授权凭证是 ticket，不是 Cookie，
 * 所以浏览器同源策略保护的"自动附带凭证"在这里根本不存在——跨站的页面拿不到 ticket，
 * 拿到了也只能用一次。反过来限制 Origin 会直接把 M4 的本地开发（localhost:5173 → 8080）
 * 拦在门外，而它挡不住任何真的攻击者（Origin 是请求头，非浏览器客户端随便写）。
 * 真正的边界是「ticket 一次性 + 300 秒 + 签发时校验会话归属」这三条。
 */
@Configuration
@EnableWebSocket
public class WsConfig implements WebSocketConfigurer {

    private final WsFrameHandler handler;

    public WsConfig(WsFrameHandler handler) {
        this.handler = handler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/sessions/*/frames").setAllowedOrigins("*");
    }

    /**
     * 上行帧的缓冲上限。
     *
     * <p>Tomcat 对 WS 文本帧的默认上限是 8KB，超了会**直接以 1009 关闭连接**——
     * 而 {@code InputEventPayload.text} 是"直接插入文本（中文等无法用键码表达）"，
     * 粘贴一段长文本很容易超过 8KB。表现是"粘贴长文本时页面突然断线"，日志里只有一条
     * 1009，排查起来毫无线索。
     *
     * <p>64KB 是够用的上限：一屏可见的输入框极少超过这个量级，而没有上限等于给
     * "一条超长文本把单条连接的内存打满"留了口子。
     */
    @Bean
    public ServletServerContainerFactoryBean webSocketContainer() {
        // 匿名子类**只为一件事**：{@code @SpringBootTest} 默认的 MOCK web 环境里没有真的
        // Servlet 容器，{@code ServletContext} 上不会有 jakarta.websocket 的 ServerContainer，
        // 父类的 afterPropertiesSet 会直接抛 "Attribute ... not found in ServletContext"，
        // 结果是**整个 Spring 上下文起不来**，所有测试一起红。
        // 这不是"测试环境要宽容"，而是这个 bean 的职责本来就只对真容器有意义：
        // 在 MockServletContext 下既没有 WS 要跑，也就没有缓冲区要调。
        // 换个做法（比如把测试全改成 RANDOM_PORT）会让每个不起服务的测试都背上一个真端口。
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean() {
            @Override
            public void afterPropertiesSet() {
                try {
                    super.afterPropertiesSet();
                } catch (IllegalStateException ex) {
                    // 只在非真容器下发生，静默跳过即可（真容器下如果还缺，说明部署方式变了，
                    // 那时这个异常会被下面这行日志暴露出来）。
                    org.slf4j.LoggerFactory.getLogger(WsConfig.class)
                            .debug("WS 容器初始化跳过（当前不是真 Servlet 容器）: {}", ex.getMessage());
                }
            }
        };
        container.setMaxTextMessageBufferSize(64 * 1024);
        container.setMaxBinaryMessageBufferSize(64 * 1024);
        return container;
    }
}
