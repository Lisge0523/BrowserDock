package com.minibrowser.server.m2.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每个会话"最近一次观察"的凭据。契约原话：
 * <blockquote>M2 每会话只保留最近一次（含元素表），旧 ID 直接 409 不执行。
 * act 执行后该 ID 即失效，下一步必须重新观察。</blockquote>
 *
 * <p>所以这里不是缓存，是**状态**：它的存在就是为了让旧 ID 能被判定为旧。
 * 如果做成"能查多少次都行"的缓存，调用方会以为一个 observationId 可以反复用，
 * 直到某天页面变了、act 点到了完全不同的东西——那是最难复盘的一类 bug。
 *
 * <p>**放内存、不放 Redis，是刻意的**：元素表跟着 worker 上那个页面走，worker 重启
 * 或者 server 重启，页面早就不是当初那一帧了。把 observationId 持久化下来，
 * 反而会造出"ID 还有效、但页面已经不是那个页面"的更坏情况。重启即全部失效，这才是对的。
 *
 * <p>一期的内存代价：每条只有一个字符串 + 一个 long，四五个会话封顶，可以忽略。
 */
@Component
public class ObservationRegistry {

    private final Map<String, Latest> latest = new ConcurrentHashMap<>();

    public record Latest(String observationId, long capturedAtMillis) {
    }

    public void put(String sessionId, String observationId, long capturedAtMillis) {
        latest.put(sessionId, new Latest(observationId, capturedAtMillis));
    }

    public Optional<Latest> get(String sessionId) {
        return Optional.ofNullable(latest.get(sessionId));
    }

    public void invalidate(String sessionId) {
        latest.remove(sessionId);
    }
}
