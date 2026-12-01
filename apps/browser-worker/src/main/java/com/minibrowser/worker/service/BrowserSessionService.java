package com.minibrowser.worker.service;

import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话管理骨架（契约 C2）。
 * 边界缺陷（一期必须在实现时解决，此处先标注）：
 * 1. 当前仅为内存 Map，进程重启即丢失；正式版需以 Redis 存状态并支持断线恢复 ≤10s；
 * 2. 控制权锁尚未实现；正式版需 Redis 锁 + 版本号 CAS，保证同一 Session 同时只有一个控制方；
 * 3. 未接 Playwright 真实进程；M2 认领人需补 createSession → Playwright 启动 Chromium。
 */
@Service
public class BrowserSessionService {

    private final Map<String, SessionState> sessions = new ConcurrentHashMap<>();

    public String createSession(String projectId) {
        String sessionId = UUID.randomUUID().toString();
        sessions.put(sessionId, new SessionState(sessionId, projectId, "STARTING"));
        return sessionId;
    }

    public SessionState getSession(String sessionId) {
        return sessions.get(sessionId);
    }

    public void stopSession(String sessionId) {
        SessionState state = sessions.get(sessionId);
        if (state != null) {
            state.status = "STOPPED";
        }
    }

    /** 会话状态可变对象；一期实现时应改为不可变 + 事件溯源，便于回放对齐。 */
    public static class SessionState {
        public final String sessionId;
        public final String projectId;
        public volatile String status;

        public SessionState(String sessionId, String projectId, String status) {
            this.sessionId = sessionId;
            this.projectId = projectId;
            this.status = status;
        }
    }
}
