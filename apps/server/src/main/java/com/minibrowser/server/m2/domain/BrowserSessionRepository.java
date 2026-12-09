package com.minibrowser.server.m2.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.Optional;

/**
 * browser_session 的读写口。
 *
 * <p>列表查询一律带 projectId：分页列表按项目过滤是最自然的，也不会因为漏写一个
 * "记得判断"就漏数据。
 *
 * <p>但**单条查询不用 {@code findByIdAndProjectId}**，用 {@code findById} 再比对归属。
 * 原因见 {@code SessionService.load}：契约要求越权返 403 而不是 404，一条查完的 SQL
 * 分不出这两种情况，只能一起返 404。
 */
public interface BrowserSessionRepository extends JpaRepository<BrowserSessionEntity, String> {

    Optional<BrowserSessionEntity> findByIdAndProjectId(String id, String projectId);

    Page<BrowserSessionEntity> findByProjectId(String projectId, Pageable pageable);

    Page<BrowserSessionEntity> findByProjectIdAndStatus(String projectId, String status, Pageable pageable);

    /** 容量判断用：CREATING / READY / STOPPING 都占着 worker，只有终态才释放。 */
    long countByStatusIn(Collection<String> statuses);
}
