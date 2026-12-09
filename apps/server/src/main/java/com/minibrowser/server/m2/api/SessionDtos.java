package com.minibrowser.server.m2.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.minibrowser.server.m2.domain.BrowserSessionEntity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * C2 会话的出入参。字段与 {@code openapi/v0.1.json} 一一对应，改契约要先改这里，
 * 反过来也一样——Java 侧没有生成器（README 里写了 Week1 才补 openapi-generator），
 * 所以这份手写 DTO 是唯一的副本，别在别处再抄第三份。
 *
 * <p>{@code @JsonInclude(NON_NULL)} 是必须的：契约里这些字段是「没传就没有这个字段」，
 * 不是「值为 null」。M6 那边按 {@code 'correlationId' in obj} 判断，多一个 null 就会误判。
 */
public final class SessionDtos {

    private SessionDtos() {
    }

    public record CreateRequest(
            String profileRef,
            String correlationId,
            String purpose,
            Viewport viewport,
            List<String> allowedDomains,
            RecordingOptions recording,
            Integer idleTimeoutSeconds) {

        public record Viewport(Integer width, Integer height) {
        }

        /** mode 一期只支持 KEYFRAMES；VIDEO 是 Week4 的预留，传了要 400。 */
        public record RecordingOptions(Boolean enabled, String mode, Integer fps) {
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SessionResponse(
            String sessionId,
            String projectId,
            String correlationId,
            String status,
            Control control,
            Viewport viewport,
            Recording recording,
            FailReason failReason,
            Long createdAt,
            Long readyAt,
            Long stoppedAt,
            Long lastFrameAt,
            Long lastActiveAt,
            Integer idleTimeoutSeconds) {

        public static SessionResponse from(BrowserSessionEntity e) {
            return new SessionResponse(
                    e.getId(),
                    e.getProjectId(),
                    e.getCorrelationId(),
                    e.getStatus(),
                    new Control(e.getControlHolder(), e.getControlVersion(), millis(e.getControlChangedAt())),
                    new Viewport(e.getViewportWidth(), e.getViewportHeight()),
                    Recording.from(e),
                    e.getFailCode() == null ? null : new FailReason(e.getFailCode(), e.getFailMessage()),
                    millis(e.getCreatedAt()),
                    millis(e.getReadyAt()),
                    millis(e.getStoppedAt()),
                    millis(e.getLastFrameAt()),
                    millis(e.getLastActiveAt()),
                    e.getIdleTimeoutSeconds());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SessionListItem(
            String sessionId,
            String projectId,
            String correlationId,
            String status,
            Control control,
            String currentUrl,
            Long idleSeconds,
            Long createdAt,
            Long lastFrameAt) {

        public static SessionListItem from(BrowserSessionEntity e, Instant now) {
            // idleSeconds 只给管理页显示"将被回收"，不参与任何判断。
            // 判据永远是 lastActiveAt + idleTimeoutSeconds，不是这个派生值。
            Long idle = e.getLastActiveAt() == null
                    ? null
                    : Math.max(0, Duration.between(e.getLastActiveAt(), now).toSeconds());
            return new SessionListItem(
                    e.getId(), e.getProjectId(), e.getCorrelationId(), e.getStatus(),
                    new Control(e.getControlHolder(), e.getControlVersion(), millis(e.getControlChangedAt())),
                    e.getCurrentUrl(), idle, millis(e.getCreatedAt()), millis(e.getLastFrameAt()));
        }
    }

    public record SessionList(List<SessionListItem> items, int page, int size, long total) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Control(String holder, int version, Long changedAt) {
    }

    public record Viewport(int width, int height) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Recording(String mode, String status, Integer frameCount, Long retentionUntil) {

        static Recording from(BrowserSessionEntity e) {
            // 没有录像能力时不返回这个对象，而不是返回一个 status=DISABLED 的空壳：
            // 空壳会让 M4 以为"录像功能存在但没开"，两者排查方向完全不同。
            if (!e.isRecordingEnabled()) {
                return null;
            }
            return new Recording(e.getRecordingMode(), e.getRecordingStatus(),
                    e.getRecordingFrameCount(), null);
        }
    }

    public record FailReason(String code, String message) {
    }

    private static Long millis(Instant t) {
        return t == null ? null : t.toEpochMilli();
    }
}
