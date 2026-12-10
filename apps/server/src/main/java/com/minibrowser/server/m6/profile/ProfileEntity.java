package com.minibrowser.server.m6.profile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * C5 Profile 的元信息表。
 *
 * <p>注意：这里只存“档案袋上的信息”，登录态密文本身不存数据库，
 * 存在 MinIO 的 profiles/{projectId}/{profileId}/v{version}.json.enc。
 */
@Entity
@Table(name = "profile")
public class ProfileEntity {

    /** prof_ + ULID，长度 40 足够。 */
    @Id
    @Column(name = "id", length = 40, nullable = false)
    private String id;

    /** C1 项目隔离，所有查询都必须带。 */
    @Column(name = "project_id", length = 64, nullable = false)
    private String projectId;

    /** 展示名；同一项目下未删除的记录里唯一。 */
    @Column(name = "name", length = 128, nullable = false)
    private String name;

    /** 目标站点，展示/筛选用，可为空。 */
    @Column(name = "site", length = 255)
    private String site;

    /** 四态：UNVERIFIED / VALID / EXPIRED / LOGGED_OUT。 */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private ProfileStatus status = ProfileStatus.UNVERIFIED;

    /** 当前版本号；每次 PUT 新版本 +1，并用它做 CAS。 */
    @Column(name = "current_version", nullable = false)
    private int currentVersion = 1;

    /** 当前版本使用的密钥版本；历史版本看对象 metadata。 */
    @Column(name = "key_version", nullable = false)
    private int keyVersion = 1;

    /** 不透明引用 prf_<profileId>@v<currentVersion>；响应必返，M2 只透传。 */
    @Column(name = "profile_ref", length = 96)
    private String profileRef;

    /** 版本元数据保留截止；max(被取代/删除后 30d, 关联任务 evidenceRetentionUntil)。 */
    @Column(name = "retention_until")
    private Instant retentionUntil;

    @Column(name = "created_by", length = 64)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "last_verified_at")
    private Instant lastVerifiedAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    /** 非空 = 已删除；墓碑，profileId 永不复用。 */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (status == null) {
            status = ProfileStatus.UNVERIFIED;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSite() {
        return site;
    }

    public void setSite(String site) {
        this.site = site;
    }

    public ProfileStatus getStatus() {
        return status;
    }

    public void setStatus(ProfileStatus status) {
        this.status = status;
    }

    public int getCurrentVersion() {
        return currentVersion;
    }

    public void setCurrentVersion(int currentVersion) {
        this.currentVersion = currentVersion;
    }

    public int getKeyVersion() {
        return keyVersion;
    }

    public void setKeyVersion(int keyVersion) {
        this.keyVersion = keyVersion;
    }

    public String getProfileRef() {
        if (profileRef == null && id != null) {
            return "prf_" + id + "@v" + currentVersion;
        }
        return profileRef;
    }

    public void setProfileRef(String profileRef) {
        this.profileRef = profileRef;
    }

    public Instant getRetentionUntil() {
        return retentionUntil;
    }

    public void setRetentionUntil(Instant retentionUntil) {
        this.retentionUntil = retentionUntil;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Instant getLastVerifiedAt() {
        return lastVerifiedAt;
    }

    public void setLastVerifiedAt(Instant lastVerifiedAt) {
        this.lastVerifiedAt = lastVerifiedAt;
    }

    public Instant getLastUsedAt() {
        return lastUsedAt;
    }

    public void setLastUsedAt(Instant lastUsedAt) {
        this.lastUsedAt = lastUsedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(Instant deletedAt) {
        this.deletedAt = deletedAt;
    }

    /** 给业务代码判断“是不是已删除”，不用每次手写 deletedAt != null。 */
    public boolean isDeleted() {
        return deletedAt != null;
    }
}
