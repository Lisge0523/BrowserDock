package com.minibrowser.server.m2.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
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

    /**
     * 按状态捞一批。**只有一个调用方**：启动时的录像恢复扫描
     * （{@code RecordingService.recover}），它要找出"录像还挂在 RECORDING"的行。
     *
     * <p>不加 {@code Pageable}：这一批的规模天然被 {@code max-sessions} 和"30 天留存期"框住，
     * 分页只会让调用方多写一层循环，而漏掉一页的后果正是"某些录像永远停在正在录"。
     */
    List<BrowserSessionEntity> findByStatusIn(Collection<String> statuses);

    /**
     * 控制权的 CAS 转让。**必须是一条 SQL**，不能在 Java 里"读出来比一下再写回去"。
     *
     * <p>那个写法在两个请求同时到达时会双双通过检查（都读到 version=3），
     * 然后各自把版本写成本地算出来的 4——两个人同时认为拿到了控制权，而库里只有一个 4。
     * 浏览器上就会出现"agent 和人在同一个页面里抢鼠标"，且日志上两条都写着"成功"。
     *
     * <p>{@code clearAutomatically} 是必须的：这是 bulk update，绕过了持久化上下文，
     * 不清的话同一个事务里 {@code findById} 会拿回更新前那个对象，
     * 表现为"CAS 成功了，返回的 version 还是旧的"。
     *
     * @return 受影响行数。0 表示版本已被别人推走 → 调用方返 409，不重试
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update BrowserSessionEntity b
               set b.controlHolder = :holder,
                   b.controlVersion = b.controlVersion + 1,
                   b.controlChangedAt = :changedAt
             where b.id = :id and b.controlVersion = :expectedVersion
            """)
    int casControl(@Param("id") String id,
                   @Param("expectedVersion") int expectedVersion,
                   @Param("holder") String holder,
                   @Param("changedAt") Instant changedAt);
}
