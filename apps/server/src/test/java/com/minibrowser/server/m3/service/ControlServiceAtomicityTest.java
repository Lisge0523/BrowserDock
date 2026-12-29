package com.minibrowser.server.m3.service;

import com.minibrowser.server.m3.agent.ModelClient;
import com.minibrowser.server.m3.client.ControlInfo;
import com.minibrowser.server.m3.client.M3ClientException;
import com.minibrowser.server.m3.client.SessionStatusInfo;
import com.minibrowser.server.m3.client.MediaClient;
import com.minibrowser.server.m3.client.ProfileClient;
import com.minibrowser.server.m3.client.SessionClient;
import com.minibrowser.server.m3.entity.AgentRunEntity;
import com.minibrowser.server.m3.entity.AgentRunEventEntity;
import com.minibrowser.server.m3.event.RunEventWriter;
import com.minibrowser.server.m3.model.RunEventType;
import com.minibrowser.server.m3.model.RunFailReason;
import com.minibrowser.server.m3.model.RunStatus;
import com.minibrowser.server.m3.repo.AgentRunEventRepository;
import com.minibrowser.server.m3.repo.AgentRunRepository;
import com.minibrowser.server.m3.run.RunRegistry;
import com.minibrowser.server.m3.run.RunRegistry.RunHandle;
import com.minibrowser.server.m3.web.M3ApiException;
import com.minibrowser.server.m3.web.dto.M3Dtos.ConfirmRequest;
import com.minibrowser.server.m3.web.dto.M3Dtos.ConfirmResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;

import java.time.Instant;
import java.util.List;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 真实 H2 + 真实 TransactionTemplate 下的终态驳回原子性验证（不是 mock 事务管理器）：
 * 当 RunFinisher 在 confirm.resolved 已写入、CAS 已执行之后写 run.finished 失败时，
 * 外层事务必须把「reject_count+1 / status=FAILED / control_version / 已写入的 confirm.resolved」一起回滚，
 * 随后补偿把 M2 控制权拨回 HUMAN 并对齐本地镜像版本；下次重试可以从回滚后的状态完整收敛到 FAILED + run.finished。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:m3controltx;DB_CLOSE_DELAY=-1")
class ControlServiceAtomicityTest {

    private static final String PROJECT = "test-project";
    private static final String TOKEN = "test-token";
    private static final String RUN = "run-atomic-1";
    private static final String TASK = "task-atomic-1";
    private static final String SESSION = "s1";

    @Autowired ControlService control;
    @Autowired AgentRunRepository runRepo;
    @Autowired AgentRunEventRepository eventRepo;
    @Autowired RunRegistry registry;
    @MockBean SessionClient sessions;
    @MockBean ModelClient model;
    @MockBean MediaClient media;
    @MockBean ProfileClient profiles;
    @SpyBean RunEventWriter writer;

    /** 真实执行器句柄（非 mock），用于验证回滚不会取消/误唤醒运行循环。 */
    private RunHandle handle;

    @BeforeEach
    void seedWaitingConfirmWithOneReject() {
        eventRepo.deleteAll();
        runRepo.deleteAll();
        AgentRunEntity run = new AgentRunEntity();
        run.setId(RUN);
        run.setTaskId(TASK);
        run.setProjectId(PROJECT);
        run.setStatus(RunStatus.WAITING_CONFIRM.name());
        run.setSessionId(SESSION);
        run.setControlVersion(2);
        run.setRejectCount(1);
        run.setStepsUsed(1);
        run.setMaxSteps(8);
        run.setBudgetTokens(1000);
        run.setTokensUsed(0);
        run.setInputTokens(0);
        run.setCachedTokens(0);
        run.setOutputTokens(0);
        run.setResultTruncated(false);
        run.setCreatedAt(Instant.now());
        runRepo.saveAndFlush(run);
        requestConfirmation();

        // 注册真实 handle：先丢弃可能残留的 pending cancel/wake（消费后立即 unregister），再注册本用例的干净句柄。
        registry.unregister(RUN);
        registry.register(RUN);
        registry.unregister(RUN);
        handle = registry.register(RUN);

        // M2: HUMAN(2) -> AGENT(3) on the first reject, compensation back to HUMAN(4), retry HUMAN(4) -> AGENT(5).
        when(sessions.transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(sessions.transferControl(SESSION, PROJECT, TOKEN, "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(sessions.transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
    }

    private int requestConfirmation() {
        return writer.append(RUN, RunEventType.CONFIRM_REQUEST, null, 1, "ask_human",
                RunStatus.WAITING_CONFIRM, null, null, null, null);
    }

    @Test
    void staleDecisionsCannotTransferControlEvenWhenTheVersionMatches() {
        int seq = runRepo.pendingConfirmSeq(RUN);
        for (String decision : java.util.List.of("approve", "reject")) {
            assertThatThrownBy(() -> control.confirm(PROJECT, TOKEN, RUN,
                    new ConfirmRequest(decision, "redo", 2, seq + 1)))
                    .isInstanceOfSatisfying(M3ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        }
        verify(sessions, never()).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 2);
        assertThat(control.confirm(PROJECT, TOKEN, RUN, new ConfirmRequest("approve", null, 2, seq)).status())
                .isEqualTo(RunStatus.RUNNING);
        assertThat(runRepo.pendingConfirmSeq(RUN)).isNull();
    }

    @Test
    void changeDuringTransferPreventsRejectAndRestoresHumanControl() {
        int seq = runRepo.pendingConfirmSeq(RUN);
        when(sessions.transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 2))
                .thenAnswer(invocation -> {
                    writer.append(RUN, RunEventType.CONFIRM_RESOLVED, null, 1, null, RunStatus.RUNNING,
                            null, null, null, null);
                    requestConfirmation();
                    return new ControlInfo("AGENT", 3, 1L);
                });
        assertThatThrownBy(() -> control.confirm(PROJECT, TOKEN, RUN, new ConfirmRequest("reject", "redo", 2, seq)))
                .isInstanceOfSatisfying(M3ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        assertThat(runRepo.pendingConfirmSeq(RUN)).isEqualTo(seq + 2);
        assertThat(runRepo.findById(RUN).orElseThrow().getRejectCount()).isEqualTo(1);
        verify(sessions).transferControl(SESSION, PROJECT, TOKEN, "HUMAN", "user_takeover", 3);
    }

    @Test
    void ambiguousPendingRequestsCannotBeDecidedByLegacyClients() {
        requestConfirmation();
        assertThat(runRepo.pendingConfirmSeq(RUN)).isNull();
        assertThatThrownBy(() -> control.confirm(PROJECT, TOKEN, RUN, new ConfirmRequest("approve", null, 2)))
                .isInstanceOfSatisfying(M3ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        verify(sessions, never()).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 2);
    }

    @Test
    void simultaneousApprovalsResolveOnlyOnce() throws Exception {
        int seq = runRepo.pendingConfirmSeq(RUN);
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Integer> decide = () -> {
                barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
                try {
                    control.confirm(PROJECT, TOKEN, RUN, new ConfirmRequest("approve", null, 2, seq));
                    return 200;
                } catch (M3ApiException ex) {
                    return ex.getStatus();
                }
            };
            var first = pool.submit(decide);
            var second = pool.submit(decide);
            assertThat(java.util.List.of(first.get(10, java.util.concurrent.TimeUnit.SECONDS),
                    second.get(10, java.util.concurrent.TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
            assertThat(eventRepo.findByRunIdOrderBySeqAsc(RUN)).extracting(AgentRunEventEntity::getType)
                    .containsExactly(RunEventType.CONFIRM_REQUEST.wire(), RunEventType.CONFIRM_RESOLVED.wire());
        } finally {
            pool.shutdownNow();
        }
    }

    @AfterEach
    void unregisterHandle() {
        registry.unregister(RUN);
    }

    @SuppressWarnings("unchecked")
    private void failFinishedEventWrite() {
        doThrow(new IllegalStateException("simulated run.finished event write failure"))
                .when(writer).appendEntityWithSeq(anyString(), any(), any(), any(), any(), any(), any(), any(), any(),
                        any(IntFunction.class));
    }

    @SuppressWarnings("unchecked")
    private void allowFinishedEventWriteAgain() {
        doCallRealMethod().when(writer).appendEntityWithSeq(anyString(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(IntFunction.class));
    }

    @SuppressWarnings("unchecked")
    private void failConfirmResolvedWrite() {
        doThrow(new IllegalStateException("simulated confirm.resolved event write failure"))
                .when(writer).append(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    private void allowConfirmResolvedWriteAgain() {
        doCallRealMethod().when(writer).append(anyString(), any(), any(), any(), any(), any(), any(), any(), any(),
                any());
    }

    @Test
    void staleApprovalRefreshesOnlyHumanVersionAndRequiresAnotherExplicitApproval() {
        when(sessions.transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 2))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "stale"));
        when(sessions.getSession(SESSION, PROJECT, TOKEN))
                .thenReturn(new SessionStatusInfo("READY", new ControlInfo("HUMAN", 4, 1L)));
        assertThatThrownBy(() -> control.confirm(PROJECT, TOKEN, RUN, new ConfirmRequest("approve", null, 2)))
                .isInstanceOfSatisfying(M3ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        var refreshed = runRepo.findById(RUN).orElseThrow();
        assertThat(refreshed.getStatus()).isEqualTo("WAITING_CONFIRM");
        assertThat(refreshed.getControlVersion()).isEqualTo(4);
        assertThat(refreshed.getRejectCount()).isEqualTo(1);
        assertThat(eventRepo.findByRunIdOrderBySeqAsc(RUN)).extracting(AgentRunEventEntity::getType)
                .containsExactly(RunEventType.CONFIRM_REQUEST.wire());
        verify(sessions, never()).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 4);
        assertThat(control.confirm(PROJECT, TOKEN, RUN, new ConfirmRequest("approve", null, 4)).status())
                .isEqualTo(RunStatus.RUNNING);
    }

    @Test
    void staleReturnResumesOnlyOnUserRetryWithRefreshedMirror() {
        assertThat(runRepo.casControl(RUN, "WAITING_CONFIRM", "WAITING_HUMAN", 2, 4)).isOne();
        when(sessions.transferControl(SESSION, PROJECT, TOKEN, "AGENT", "user_release", 4))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "stale"));
        when(sessions.getSession(SESSION, PROJECT, TOKEN))
                .thenReturn(new SessionStatusInfo("READY", new ControlInfo("HUMAN", 6, 1L)));
        when(sessions.transferControl(SESSION, PROJECT, TOKEN, "AGENT", "user_release", 6))
                .thenReturn(new ControlInfo("AGENT", 7, 2L));
        assertThatThrownBy(() -> control.returnControl(PROJECT, TOKEN, RUN))
                .isInstanceOfSatisfying(M3ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        assertThat(runRepo.findById(RUN).orElseThrow().getControlVersion()).isEqualTo(6);
        assertThat(eventRepo.findByRunIdOrderBySeqAsc(RUN)).extracting(AgentRunEventEntity::getType)
                .containsExactly(RunEventType.CONFIRM_REQUEST.wire());
        assertThat(control.returnControl(PROJECT, TOKEN, RUN).status()).isEqualTo(RunStatus.RUNNING);
        assertThat(runRepo.findById(RUN).orElseThrow().getControlVersion()).isEqualTo(7);
        assertThat(eventRepo.findByRunIdOrderBySeqAsc(RUN)).hasSize(2);
    }

    @Test
    void refreshDoesNotOverwriteChangedSessionStatusOrVersion() {
        assertThat(runRepo.alignWaitingControl(RUN, PROJECT, "other", "WAITING_CONFIRM", 2, 4)).isZero();
        assertThat(runRepo.alignWaitingControl(RUN, PROJECT, SESSION, "WAITING_HUMAN", 2, 4)).isZero();
        assertThat(runRepo.alignWaitingControl(RUN, PROJECT, SESSION, "WAITING_CONFIRM", 1, 4)).isZero();
        assertThat(runRepo.alignWaitingControl(RUN, PROJECT, SESSION, "WAITING_CONFIRM", 2, 1)).isZero();
        assertThat(runRepo.findById(RUN).orElseThrow().getControlVersion()).isEqualTo(2);
    }

    @Test
    void belowMaxRejectEventWriteFailureRollsBackCasAndCompensatesM2ThenRetryResumesRun() {
        // Below maxRejects (0 -> 1): reject should resume RUNNING, not terminal FAILED.
        AgentRunEntity seeded = runRepo.findById(RUN).orElseThrow();
        seeded.setRejectCount(0);
        runRepo.saveAndFlush(seeded);
        failConfirmResolvedWrite();

        assertThatThrownBy(() -> control.confirm(PROJECT, TOKEN, RUN,
                new ConfirmRequest("reject", "redo step", 2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("simulated confirm.resolved event write failure");

        // CAS (WAITING_CONFIRM -> RUNNING, reject_count+1, version 3) was rolled back with the failed event write;
        // M2 was compensated back to HUMAN(4) and the local mirror was realigned to 4.
        AgentRunEntity afterFailure = runRepo.findById(RUN).orElseThrow();
        assertThat(afterFailure.getStatus()).isEqualTo(RunStatus.WAITING_CONFIRM.name());
        assertThat(afterFailure.getRejectCount()).isEqualTo(0);
        assertThat(afterFailure.getControlVersion()).isEqualTo(4);
        assertThat(eventRepo.findByRunIdOrderBySeqAsc(RUN)).extracting(AgentRunEventEntity::getType)
                .containsExactly(RunEventType.CONFIRM_REQUEST.wire());
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 2);
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "HUMAN", "user_takeover", 3);

        // Retry with the realigned version commits CAS + event together and resumes the loop.
        allowConfirmResolvedWriteAgain();
        ConfirmResponse response = control.confirm(PROJECT, TOKEN, RUN,
                new ConfirmRequest("reject", "redo step", 4));
        assertThat(response.status()).isEqualTo(RunStatus.RUNNING);
        assertThat(response.rejectCount()).isEqualTo(1);

        AgentRunEntity running = runRepo.findById(RUN).orElseThrow();
        assertThat(running.getStatus()).isEqualTo(RunStatus.RUNNING.name());
        assertThat(running.getRejectCount()).isEqualTo(1);
        assertThat(running.getControlVersion()).isEqualTo(5);
        List<AgentRunEventEntity> events = eventRepo.findByRunIdOrderBySeqAsc(RUN);
        assertThat(events).extracting(AgentRunEventEntity::getType)
                .containsExactly(RunEventType.CONFIRM_REQUEST.wire(), RunEventType.CONFIRM_RESOLVED.wire());
        assertThat(events.get(1).getSeq()).isEqualTo(2);
        assertThat(events.get(1).getStatus()).isEqualTo(RunStatus.RUNNING.name());
        assertThat(events.get(1).getPayload()).contains("\"decision\":\"reject\"").contains("\"rejectCount\":1");
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 4);
    }

    @Test
    void terminalRejectEventWriteFailureRollsBackWholeLocalTransactionThenCompensatesAndRetryConverges() {
        failFinishedEventWrite();

        // Second reject reaches maxRejects=2 -> terminal FAILED path. M2 first moves to AGENT(3), then local tx
        // fails twice while writing run.finished, so the outer catch compensates M2 back to HUMAN(4).
        assertThatThrownBy(() -> control.confirm(PROJECT, TOKEN, RUN,
                new ConfirmRequest("reject", "still wrong", 2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("simulated run.finished event write failure");

        // ---- DB truth after rollback + mirror realignment: no half state survived ----
        AgentRunEntity afterFailure = runRepo.findById(RUN).orElseThrow();
        assertThat(afterFailure.getStatus()).isEqualTo(RunStatus.WAITING_CONFIRM.name());
        assertThat(afterFailure.getRejectCount()).isEqualTo(1);
        assertThat(afterFailure.getControlVersion()).isEqualTo(4);
        assertThat(afterFailure.getErrorCode()).isNull();
        assertThat(afterFailure.getFinishedAt()).isNull();
        assertThat(eventRepo.findByRunIdOrderBySeqAsc(RUN)).extracting(AgentRunEventEntity::getType)
                .containsExactly(RunEventType.CONFIRM_REQUEST.wire());

        // Real CONFIRM_RESOLVED was written first inside the transaction (twice, one per retry) and rolled back.
        verify(writer, times(2)).append(eq(RUN), eq(RunEventType.CONFIRM_RESOLVED), any(), any(), any(), any(),
                any(), any(), any(), any());
        verify(writer, times(2)).appendEntityWithSeq(eq(RUN), eq(RunEventType.RUN_FINISHED), any(), any(), any(),
                any(), any(), any(), any(), any(IntFunction.class));
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 2);
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "HUMAN", "user_takeover", 3);
        verify(sessions, never()).stopSession(any(), any(), any());

        // ---- transient fault healed: retry with mirror version 4 converges atomically ----
        allowFinishedEventWriteAgain();

        ConfirmResponse response = control.confirm(PROJECT, TOKEN, RUN,
                new ConfirmRequest("reject", "still wrong", 4));
        assertThat(response.status()).isEqualTo(RunStatus.FAILED);
        assertThat(response.rejectCount()).isEqualTo(2);

        AgentRunEntity finished = runRepo.findById(RUN).orElseThrow();
        assertThat(finished.getStatus()).isEqualTo(RunStatus.FAILED.name());
        assertThat(finished.getRejectCount()).isEqualTo(2);
        assertThat(finished.getControlVersion()).isEqualTo(5);
        assertThat(finished.getErrorCode()).isEqualTo(RunFailReason.REJECTED_TWICE.name());
        assertThat(finished.getFailureSeq()).isEqualTo(2);
        assertThat(finished.getFinishedAt()).isNotNull();

        List<AgentRunEventEntity> events = eventRepo.findByRunIdOrderBySeqAsc(RUN);
        assertThat(events).extracting(AgentRunEventEntity::getType)
                .containsExactly(RunEventType.CONFIRM_REQUEST.wire(), RunEventType.CONFIRM_RESOLVED.wire(), RunEventType.RUN_FINISHED.wire());
        assertThat(events.get(1).getSeq()).isEqualTo(2);
        assertThat(events.get(2).getSeq()).isEqualTo(3);
        assertThat(events.get(1).getPayload()).contains("\"decision\":\"reject\"").contains("\"rejectCount\":2");
        assertThat(events.get(2).getStatus()).isEqualTo(RunStatus.FAILED.name());
        assertThat(events.get(2).getErrorCode()).isEqualTo(RunFailReason.REJECTED_TWICE.name());
        assertThat(events.get(2).getPayload()).contains("\"failureSeq\":2");
        // The successful attempt moved M2 once (4 -> 5); the failed attempts' transfer 2 -> 3 was earlier.
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 4);
        // Committed terminal reject runs the deferred side effects exactly once after commit.
        assertThat(handle.isCancelled()).isTrue();
        verify(sessions, times(1)).stopSession(eq(SESSION), eq(PROJECT), isNull());
    }

    @Test
    void terminalRejectRollbackKeepsExecutorHandleAliveSoNextApproveCanWakeIt() {
        failFinishedEventWrite();

        // Second reject reaches maxRejects=2 -> terminal path. Both local transaction attempts fail while writing
        // run.finished, so the DB rolls back and the outer catch compensates M2 back to HUMAN(4).
        assertThatThrownBy(() -> control.confirm(PROJECT, TOKEN, RUN,
                new ConfirmRequest("reject", "still wrong", 2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("simulated run.finished event write failure");

        // ---- DB rolled back + M2 compensated, but rolled-back transaction must NOT run terminal side effects ----
        AgentRunEntity afterFailure = runRepo.findById(RUN).orElseThrow();
        assertThat(afterFailure.getStatus()).isEqualTo(RunStatus.WAITING_CONFIRM.name());
        assertThat(afterFailure.getRejectCount()).isEqualTo(1);
        assertThat(afterFailure.getControlVersion()).isEqualTo(4);
        assertThat(afterFailure.getErrorCode()).isNull();
        assertThat(afterFailure.getFinishedAt()).isNull();
        assertThat(eventRepo.findByRunIdOrderBySeqAsc(RUN)).extracting(AgentRunEventEntity::getType)
                .containsExactly(RunEventType.CONFIRM_REQUEST.wire());

        assertThat(handle.isActive()).isTrue();
        assertThat(handle.isCancelled()).isFalse();
        assertThat(handle.isExited()).isFalse();
        assertThat(registry.isActive(RUN)).isTrue();
        assertThat(registry.isCancelled(RUN)).isFalse();
        verify(sessions, never()).stopSession(any(), any(), any());
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 2);
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "HUMAN", "user_takeover", 3);

        // ---- transient fault healed: approve with mirrored version 4 resumes RUNNING and wakes the live handle ----
        allowFinishedEventWriteAgain();
        ConfirmResponse response = control.confirm(PROJECT, TOKEN, RUN,
                new ConfirmRequest("approve", "looks good", 4));
        assertThat(response.status()).isEqualTo(RunStatus.RUNNING);
        assertThat(response.rejectCount()).isEqualTo(1);

        AgentRunEntity running = runRepo.findById(RUN).orElseThrow();
        assertThat(running.getStatus()).isEqualTo(RunStatus.RUNNING.name());
        assertThat(running.getRejectCount()).isEqualTo(1);
        assertThat(running.getControlVersion()).isEqualTo(5);
        assertThat(running.getErrorCode()).isNull();
        assertThat(running.getFinishedAt()).isNull();
        List<AgentRunEventEntity> events = eventRepo.findByRunIdOrderBySeqAsc(RUN);
        assertThat(events).extracting(AgentRunEventEntity::getType)
                .containsExactly(RunEventType.CONFIRM_REQUEST.wire(), RunEventType.CONFIRM_RESOLVED.wire());
        assertThat(events.get(1).getSeq()).isEqualTo(2);
        assertThat(events.get(1).getStatus()).isEqualTo(RunStatus.RUNNING.name());
        assertThat(events.get(1).getPayload()).contains("\"decision\":\"approve\"");

        // The real handle survived the rolled-back terminal reject and immediately consumes approve's wake signal.
        assertThat(handle.isActive()).isTrue();
        assertThat(handle.isCancelled()).isFalse();
        long parkStartNanos = System.nanoTime();
        boolean woken = handle.park(1000L);
        long parkElapsedMs = (System.nanoTime() - parkStartNanos) / 1_000_000L;
        assertThat(woken).isTrue();
        assertThat(parkElapsedMs).isLessThan(500L);

        verify(sessions, never()).stopSession(any(), any(), any());
        verify(sessions, times(1)).transferControl(SESSION, PROJECT, TOKEN, "AGENT", "agent_handover", 4);
    }
}
