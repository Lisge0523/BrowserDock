package com.minibrowser.server.m6.eval;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * C6 评测批次里的一个任务（执行态）。
 *
 * <p>判定态（成功/失败）在 {@link EvalResultEntity}，两者不要混用。
 */
@Entity
@Table(name = "eval_task")
public class EvalTaskEntity {

    @Id
    @Column(name = "id", length = 40, nullable = false)
    private String id;

    @Column(name = "run_id", length = 40, nullable = false)
    private String runId;

    @Column(name = "m3_run_id", length = 36)
    private String m3RunId;

    @Column(name = "task_id", length = 128, nullable = false)
    private String taskId;

    @Column(name = "task_version", length = 64)
    private String taskVersion;

    /** QUEUED / RUNNING / SUCCEEDED / FAILED / ERROR / CANCELLED。 */
    @Column(name = "status", length = 16, nullable = false)
    private String status = "QUEUED";

    @Column(name = "attempt", nullable = false)
    private int attempt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @PrePersist
    void onCreate() {
        if (status == null) {
            status = "QUEUED";
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getRunId() {
        return runId;
    }

    public String getM3RunId() {
        return m3RunId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }

    public void setM3RunId(String m3RunId) {
        this.m3RunId = m3RunId;
    }

    public String getTaskId() {
        return taskId;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public String getTaskVersion() {
        return taskVersion;
    }

    public void setTaskVersion(String taskVersion) {
        this.taskVersion = taskVersion;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public int getAttempt() {
        return attempt;
    }

    public void setAttempt(int attempt) {
        this.attempt = attempt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
}
