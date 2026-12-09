package com.minibrowser.server.m2.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * browser_session 的 JPA 映射，列与 {@code db/schema.sql} 一一对应（31 列）。
 *
 * <p>为什么用 {@code String} 存状态和控制方，而不是 Java enum：
 * schema.sql 里这几列就是 VARCHAR 且刻意不加 CHECK（加一个状态值就要改表，一期不值得）。
 * 用 enum 会让 Hibernate 多一层校验，而真正该拦的地方是 Service 的状态机——
 * 那里知道"从哪个状态能不能到哪个状态"，数据库不知道。详见《详细设计》§6.6 枚举表。
 *
 * <p>时间列统一 {@link Instant}，对应 TIMESTAMP。不用 {@code LocalDateTime}：
 * 库里存的是瞬时点，不是墙上时间，用 LocalDateTime 会在跨时区时静默错位。
 */
@Entity
@Table(name = "browser_session")
public class BrowserSessionEntity {

    @Id
    @Column(name = "id", length = 36, nullable = false)
    private String id;

    @Column(name = "project_id", length = 64, nullable = false)
    private String projectId;

    /** C5 Profile 引用，形如 prf_xxx@v3。M2 只透传，不解析。 */
    @Column(name = "profile_ref", length = 128)
    private String profileRef;

    /** 调用方业务标识（M3 传 runId）。M2 只存不用：不解析、不校验语义、不参与判断。 */
    @Column(name = "correlation_id", length = 64)
    private String correlationId;

    @Column(name = "worker_id", length = 64)
    private String workerId;

    @Column(name = "status", length = 24, nullable = false)
    private String status;

    @Column(name = "control_holder", length = 16, nullable = false)
    private String controlHolder;

    @Column(name = "control_version", nullable = false)
    private int controlVersion;

    @Column(name = "control_changed_at")
    private Instant controlChangedAt;

    @Column(name = "viewport_width", nullable = false)
    private int viewportWidth;

    @Column(name = "viewport_height", nullable = false)
    private int viewportHeight;

    /** 域名白名单 JSON 数组；TEXT 而不是 VARCHAR(n)，见 schema.sql 里的注释。 */
    @Column(name = "allowed_domains", columnDefinition = "TEXT")
    private String allowedDomains;

    @Column(name = "recording_enabled", nullable = false)
    private boolean recordingEnabled;

    @Column(name = "recording_mode", length = 16, nullable = false)
    private String recordingMode;

    @Column(name = "recording_status", length = 16)
    private String recordingStatus;

    @Column(name = "recording_manifest_key", length = 256)
    private String recordingManifestKey;

    @Column(name = "recording_frame_count", nullable = false)
    private int recordingFrameCount;

    @Column(name = "recording_duration_ms")
    private Long recordingDurationMs;

    @Column(name = "recording_video_key", length = 256)
    private String recordingVideoKey;

    @Column(name = "screenshot_count", nullable = false)
    private int screenshotCount;

    @Column(name = "current_url", columnDefinition = "TEXT")
    private String currentUrl;

    @Column(name = "fail_code", length = 48)
    private String failCode;

    @Column(name = "fail_message", length = 512)
    private String failMessage;

    @Column(name = "stop_reason", length = 24)
    private String stopReason;

    @Column(name = "idle_timeout_seconds", nullable = false)
    private int idleTimeoutSeconds;

    /** 空闲起点。回收扫描按 (status, idle_since) 走索引，不扫全表。 */
    @Column(name = "idle_since")
    private Instant idleSince;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "stopped_at")
    private Instant stoppedAt;

    @Column(name = "last_frame_at")
    private Instant lastFrameAt;

    /** 空闲回收的唯一计时锚点。只读接口不更新它，见契约 idleTimeoutSeconds 的说明。 */
    @Column(name = "last_active_at")
    private Instant lastActiveAt;

    protected BrowserSessionEntity() {
        // JPA 需要无参构造；业务代码一律走 newSession()，别直接 new
    }

    /** 新建一个还没落库的会话骨架。字段由 Service 按状态机填，这里只保证"能 new"。 */
    public static BrowserSessionEntity newSession() {
        return new BrowserSessionEntity();
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getProjectId() {
        return projectId;
    }

    public void setProjectId(String projectId) {
        this.projectId = projectId;
    }

    public String getProfileRef() {
        return profileRef;
    }

    public void setProfileRef(String profileRef) {
        this.profileRef = profileRef;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public String getWorkerId() {
        return workerId;
    }

    public void setWorkerId(String workerId) {
        this.workerId = workerId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getControlHolder() {
        return controlHolder;
    }

    public void setControlHolder(String controlHolder) {
        this.controlHolder = controlHolder;
    }

    public int getControlVersion() {
        return controlVersion;
    }

    public void setControlVersion(int controlVersion) {
        this.controlVersion = controlVersion;
    }

    public Instant getControlChangedAt() {
        return controlChangedAt;
    }

    public void setControlChangedAt(Instant controlChangedAt) {
        this.controlChangedAt = controlChangedAt;
    }

    public int getViewportWidth() {
        return viewportWidth;
    }

    public void setViewportWidth(int viewportWidth) {
        this.viewportWidth = viewportWidth;
    }

    public int getViewportHeight() {
        return viewportHeight;
    }

    public void setViewportHeight(int viewportHeight) {
        this.viewportHeight = viewportHeight;
    }

    public String getAllowedDomains() {
        return allowedDomains;
    }

    public void setAllowedDomains(String allowedDomains) {
        this.allowedDomains = allowedDomains;
    }

    public boolean isRecordingEnabled() {
        return recordingEnabled;
    }

    public void setRecordingEnabled(boolean recordingEnabled) {
        this.recordingEnabled = recordingEnabled;
    }

    public String getRecordingMode() {
        return recordingMode;
    }

    public void setRecordingMode(String recordingMode) {
        this.recordingMode = recordingMode;
    }

    public String getRecordingStatus() {
        return recordingStatus;
    }

    public void setRecordingStatus(String recordingStatus) {
        this.recordingStatus = recordingStatus;
    }

    public String getRecordingManifestKey() {
        return recordingManifestKey;
    }

    public void setRecordingManifestKey(String recordingManifestKey) {
        this.recordingManifestKey = recordingManifestKey;
    }

    public int getRecordingFrameCount() {
        return recordingFrameCount;
    }

    public void setRecordingFrameCount(int recordingFrameCount) {
        this.recordingFrameCount = recordingFrameCount;
    }

    public Long getRecordingDurationMs() {
        return recordingDurationMs;
    }

    public void setRecordingDurationMs(Long recordingDurationMs) {
        this.recordingDurationMs = recordingDurationMs;
    }

    public String getRecordingVideoKey() {
        return recordingVideoKey;
    }

    public void setRecordingVideoKey(String recordingVideoKey) {
        this.recordingVideoKey = recordingVideoKey;
    }

    public int getScreenshotCount() {
        return screenshotCount;
    }

    public void setScreenshotCount(int screenshotCount) {
        this.screenshotCount = screenshotCount;
    }

    public String getCurrentUrl() {
        return currentUrl;
    }

    public void setCurrentUrl(String currentUrl) {
        this.currentUrl = currentUrl;
    }

    public String getFailCode() {
        return failCode;
    }

    public void setFailCode(String failCode) {
        this.failCode = failCode;
    }

    public String getFailMessage() {
        return failMessage;
    }

    public void setFailMessage(String failMessage) {
        this.failMessage = failMessage;
    }

    public String getStopReason() {
        return stopReason;
    }

    public void setStopReason(String stopReason) {
        this.stopReason = stopReason;
    }

    public int getIdleTimeoutSeconds() {
        return idleTimeoutSeconds;
    }

    public void setIdleTimeoutSeconds(int idleTimeoutSeconds) {
        this.idleTimeoutSeconds = idleTimeoutSeconds;
    }

    public Instant getIdleSince() {
        return idleSince;
    }

    public void setIdleSince(Instant idleSince) {
        this.idleSince = idleSince;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getReadyAt() {
        return readyAt;
    }

    public void setReadyAt(Instant readyAt) {
        this.readyAt = readyAt;
    }

    public Instant getStoppedAt() {
        return stoppedAt;
    }

    public void setStoppedAt(Instant stoppedAt) {
        this.stoppedAt = stoppedAt;
    }

    public Instant getLastFrameAt() {
        return lastFrameAt;
    }

    public void setLastFrameAt(Instant lastFrameAt) {
        this.lastFrameAt = lastFrameAt;
    }

    public Instant getLastActiveAt() {
        return lastActiveAt;
    }

    public void setLastActiveAt(Instant lastActiveAt) {
        this.lastActiveAt = lastActiveAt;
    }
}
