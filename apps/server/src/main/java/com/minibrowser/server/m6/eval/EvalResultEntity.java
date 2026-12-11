package com.minibrowser.server.m6.eval;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * C6 一个任务的最终结果；一个 eval_task 只有一条。
 */
@Entity
@Table(name = "eval_result")
public class EvalResultEntity {

    @Id
    @Column(name = "id", length = 40, nullable = false)
    private String id;

    @Column(name = "task_pk", length = 40, nullable = false, unique = true)
    private String taskPk;

    @Column(name = "run_id", length = 40, nullable = false)
    private String runId;

    /** SUCCESS / FAILED / ERROR。 */
    @Column(name = "outcome", length = 16, nullable = false)
    private String outcome;

    /** 9 类；含 LOGIN_REQUIRED。 */
    @Column(name = "failure_category", length = 32, nullable = false)
    private String failureCategory = "NONE";

    /** OFFICIAL / WEBJUDGE / HUMAN。 */
    @Column(name = "judge_source", length = 16)
    private String judgeSource;

    @Column(name = "steps")
    private Integer steps;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "token_in")
    private Integer tokenIn;

    @Column(name = "token_out")
    private Integer tokenOut;

    @Column(name = "cached_tokens")
    private Integer cachedTokens;

    @Column(name = "cost", precision = 12, scale = 6)
    private BigDecimal cost;

    @Column(name = "trajectory_key", length = 512)
    private String trajectoryKey;

    @Column(name = "screenshot_key", length = 512)
    private String screenshotKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (failureCategory == null) {
            failureCategory = "NONE";
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTaskPk() {
        return taskPk;
    }

    public void setTaskPk(String taskPk) {
        this.taskPk = taskPk;
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getFailureCategory() {
        return failureCategory;
    }

    public void setFailureCategory(String failureCategory) {
        this.failureCategory = failureCategory;
    }

    public String getJudgeSource() {
        return judgeSource;
    }

    public void setJudgeSource(String judgeSource) {
        this.judgeSource = judgeSource;
    }

    public Integer getSteps() {
        return steps;
    }

    public void setSteps(Integer steps) {
        this.steps = steps;
    }

    public Integer getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(Integer latencyMs) {
        this.latencyMs = latencyMs;
    }

    public Integer getTokenIn() {
        return tokenIn;
    }

    public void setTokenIn(Integer tokenIn) {
        this.tokenIn = tokenIn;
    }

    public Integer getTokenOut() {
        return tokenOut;
    }

    public void setTokenOut(Integer tokenOut) {
        this.tokenOut = tokenOut;
    }

    public Integer getCachedTokens() {
        return cachedTokens;
    }

    public void setCachedTokens(Integer cachedTokens) {
        this.cachedTokens = cachedTokens;
    }

    public BigDecimal getCost() {
        return cost;
    }

    public void setCost(BigDecimal cost) {
        this.cost = cost;
    }

    public String getTrajectoryKey() {
        return trajectoryKey;
    }

    public void setTrajectoryKey(String trajectoryKey) {
        this.trajectoryKey = trajectoryKey;
    }

    public String getScreenshotKey() {
        return screenshotKey;
    }

    public void setScreenshotKey(String screenshotKey) {
        this.screenshotKey = screenshotKey;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
