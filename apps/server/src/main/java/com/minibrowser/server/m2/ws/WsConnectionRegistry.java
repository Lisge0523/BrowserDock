package com.minibrowser.server.m2.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 每个会话当前活着几条画面订阅连接。
 *
 * <p>契约 §2.5：**同一个会话允许多条连接**——AI 在操作、人在旁边看、M4 在录、M6 在评测，
 * 这几件事本来就同时发生。上限 8 条，超了 4429。所以这个类不是"每会话一个连接"的锁，
 * 而是一张"谁在看"的表。
 *
 * <p>它同时是**下行文本帧的唯一出口**：{@code control} / {@code status} 的广播都从这里走，
 * 因为只有这里知道"现在有谁在听"。让服务层自己去遍历连接，等于把连接生命周期
 * （注册/注销/关闭）的知识散到业务代码里。
 */
@Component
public class WsConnectionRegistry {

    private static final Logger log = LoggerFactory.getLogger(WsConnectionRegistry.class);

    private final Map<String, Set<WsConnection>> byViewers = new ConcurrentHashMap<>();
    private final ObjectMapper json;
    private final int maxConnections;

    public WsConnectionRegistry(ObjectMapper json,
                                @Value("${app.m2.ws-max-connections:8}") int maxConnections) {
        this.json = json;
        this.maxConnections = maxConnections;
    }

    public enum Admission {
        /** 收下了。 */
        OK,
        /** 该会话已经 8 条了。握手侧要回 4429。 */
        AT_CAPACITY
    }

    /**
     * 登记一条新连接。
     *
     * <p>容量判断与加入必须在**同一个锁**里完成，否则 8 条同时在握手时会全部看到
     * {@code size() == 7} 然后一起加进去——上限就形同虚设，而这恰恰是最容易发生的一刻
     * （前端重连风暴、M4 的录制端同时开多个 tab）。
     */
    public Admission register(WsConnection conn) {
        AtomicBoolean admitted = new AtomicBoolean();
        byViewers.compute(conn.sessionId(), (id, current) -> {
            Set<WsConnection> views = current == null ? new CopyOnWriteArraySet<>() : current;
            if (views.size() < maxConnections) {
                views.add(conn);
                admitted.set(true);
            }
            return views;
        });
        return admitted.get() ? Admission.OK : Admission.AT_CAPACITY;
    }

    public void unregister(WsConnection conn) {
        // 同会话的注册、注销按键串行。旧连接的迟到关闭不能删掉新订阅。
        byViewers.computeIfPresent(conn.sessionId(), (id, views) -> {
            views.remove(conn);
            return views.isEmpty() ? null : views;
        });
    }

    public int count(String sessionId) {
        Set<WsConnection> views = byViewers.get(sessionId);
        return views == null ? 0 : views.size();
    }

    public List<WsConnection> connections(String sessionId) {
        Set<WsConnection> views = byViewers.get(sessionId);
        return views == null ? List.of() : new ArrayList<>(views);
    }

    /** 有观众才需要生产画面。帧泵按这个判断"这个会话要不要花钱截图"。 */
    public boolean hasViewers(String sessionId) {
        return count(sessionId) > 0;
    }

    public Set<String> viewedSessions() {
        return Set.copyOf(byViewers.keySet());
    }

    /**
     * 广播一条下行文本帧给某会话的所有连接。
     *
     * <p>序列化**只做一次**：一帧 {@code control} 发给 8 条连接却序列化 8 次，
     * 是那种"平时看不出来、压测时才发现"的浪费。序列化失败就整条广播放弃——
     * 半条 JSON 发出去会让客户端解析崩掉，那比"这次没通知到"严重得多。
     */
    public void broadcast(String sessionId, Object frame) {
        String text;
        try {
            text = json.writeValueAsString(frame);
        } catch (Exception ex) {
            log.error("M2 WS 下行帧序列化失败，本次广播放弃: {}", frame, ex);
            return;
        }
        for (WsConnection conn : connections(sessionId)) {
            conn.sendText(text);
        }
    }

    /** 关掉某会话的所有连接，并按契约语义给一个关闭码。 */
    public void closeSession(String sessionId, int code, String reason) {
        for (WsConnection conn : connections(sessionId)) {
            conn.close(code, reason);
            unregister(conn);
        }
    }

    /** 心跳用：所有会话的所有连接。 */
    public List<WsConnection> all() {
        List<WsConnection> all = new ArrayList<>();
        for (Set<WsConnection> views : byViewers.values()) {
            all.addAll(views);
        }
        return all;
    }
}
