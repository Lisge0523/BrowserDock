package com.minibrowser.server.m2.worker;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * 通过 HTTP 调 browser-worker。
 *
 * <p>超时分成两档，因为两件事的合理耗时差一个数量级：
 * <ul>
 *   <li>{@code start} 要等 Playwright 起一个真 Chromium，冷启动 3~8 秒很正常。
 *       超时设短了会把"正常但慢"误判成"worker 挂了"，调用方拿到 503 去重试，
 *       反而堆出一串起不来的浏览器进程。</li>
 *   <li>{@code stop} 只是关进程，5 秒还关不掉就说明出问题了，不该继续等。</li>
 * </ul>
 */
@Component
public class HttpWorkerGateway implements WorkerGateway {

    private static final Logger log = LoggerFactory.getLogger(HttpWorkerGateway.class);

    private final String workerUrl;
    private final RestClient http;
    private final RestClient httpLong;

    public HttpWorkerGateway(
            @Value("${app.m2.worker-url:http://localhost:8081}") String workerUrl,
            @Value("${app.m2.worker-start-timeout-ms:15000}") long startTimeoutMs,
            @Value("${app.m2.worker-stop-timeout-ms:5000}") long stopTimeoutMs) {
        this.workerUrl = workerUrl;
        this.http = client(workerUrl, stopTimeoutMs);
        this.httpLong = client(workerUrl, startTimeoutMs);
    }

    private static RestClient client(String baseUrl, long timeoutMs) {
        HttpClient jdk = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.min(timeoutMs, 3000)))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public WorkerHandle start(String sessionId, int width, int height) {
        try {
            WorkerStartResponse res = httpLong.post()
                    .uri("/internal/sessions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("sessionId", sessionId,
                            "viewport", Map.of("width", width, "height", height)))
                    .retrieve()
                    .body(WorkerStartResponse.class);
            if (res == null || res.workerId() == null) {
                throw new WorkerUnavailableException("worker 返回空响应，sessionId=" + sessionId);
            }
            log.info("M2 worker 已启动会话 {} -> {}", sessionId, res.workerId());
            return new WorkerHandle(res.workerId(), workerUrl);
        } catch (WorkerUnavailableException e) {
            throw e;
        } catch (Exception e) {
            throw new WorkerUnavailableException("调用 worker 启动失败，sessionId=" + sessionId, e);
        }
    }

    @Override
    public void stop(String sessionId) {
        try {
            http.delete()
                    .uri("/internal/sessions/{id}", sessionId)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            // 幂等语义：worker 说"没这个会话"不算错误，会话本来就要没了。
            // 连不上也只记日志——停会话是回收动作，不能因为 worker 挂了就把状态机卡在 STOPPING。
            log.warn("M2 通知 worker 关闭会话 {} 失败（按已关闭处理）: {}", sessionId, e.toString());
        }
    }

    @Override
    public boolean isAlive(String sessionId) {
        try {
            http.get()
                    .uri("/internal/sessions/{id}", sessionId)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public Capture capture(String sessionId, int quality, int maxNodes) {
        WorkerObservationResponse res;
        try {
            res = httpLong.get()
                    .uri("/internal/sessions/{id}/observation?quality={q}", sessionId, quality)
                    .retrieve()
                    .body(WorkerObservationResponse.class);
        } catch (Exception e) {
            throw new WorkerUnavailableException("调用 worker 取观察失败，sessionId=" + sessionId, e);
        }
        if (res == null) {
            throw new WorkerUnavailableException("worker 返回空观察，sessionId=" + sessionId);
        }
        byte[] jpeg = null;
        int shotW = 0;
        int shotH = 0;
        if (res.screenshot() != null && res.screenshot().base64() != null) {
            try {
                jpeg = Base64.getDecoder().decode(res.screenshot().base64());
                shotW = res.screenshot().width();
                shotH = res.screenshot().height();
            } catch (IllegalArgumentException e) {
                // base64 坏了不是"没有图"，是传输被截断。按无图继续比抛 500 合理：
                // 观察的主体是节点表，图只是附件。
                log.warn("worker 返回的截图 base64 解不开，按无图继续，sessionId={}", sessionId);
                jpeg = null;
            }
        }
        int vw = res.viewport() == null ? 0 : res.viewport().width();
        int vh = res.viewport() == null ? 0 : res.viewport().height();
        List<Node> nodes = res.nodes() == null ? List.of() : res.nodes();
        return new Capture(res.url(), res.title(), vw, vh, nodes,
                res.nodeTotal(), res.truncated(), jpeg, shotW, shotH);
    }

    record WorkerStartResponse(String workerId) {
    }

    /**
     * worker 的原始响应。字段名和 {@code WorkerObservation} 一一对应。
     *
     * <p>这里不复用对外契约的 DTO：内部结构变了不该惊动契约，契约变了也不该逼 worker 跟着改。
     * 中间这层映射看起来是"重复定义"，实际上是把两个独立演进的东西隔开的那道墙。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record WorkerObservationResponse(String url, String title, Viewport viewport,
                                     int nodeTotal, boolean truncated,
                                     List<Node> nodes, Shot screenshot) {
        record Viewport(int width, int height) {
        }

        record Shot(int width, int height, String format, String base64) {
        }
    }
}
