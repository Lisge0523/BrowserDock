package com.minibrowser.server.m3.service;

import com.minibrowser.server.m3.client.ControlInfo;
import com.minibrowser.server.m3.client.M3ClientException;
import com.minibrowser.server.m3.client.SessionClient;
import com.minibrowser.server.m3.client.SessionStatusInfo;
import com.minibrowser.server.m3.config.M3Properties;
import com.minibrowser.server.m3.entity.AgentRunEntity;
import com.minibrowser.server.m3.event.RunEventWriter;
import com.minibrowser.server.m3.model.Actor;
import com.minibrowser.server.m3.model.RunFailReason;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.minibrowser.server.m3.model.RunEventType;
import com.minibrowser.server.m3.model.RunStatus;
import com.minibrowser.server.m3.repo.AgentRunRepository;
import com.minibrowser.server.m3.run.RunCredentials;
import com.minibrowser.server.m3.run.RunFinisher;
import com.minibrowser.server.m3.run.RunRegistry;
import com.minibrowser.server.m3.web.M3ApiException;
import com.minibrowser.server.m3.web.dto.M3Dtos.ConfirmRequest;
import com.minibrowser.server.m3.web.dto.M3Dtos.ConfirmResponse;
import com.minibrowser.server.m3.web.dto.M3Dtos.RunStatusResponse;
import com.minibrowser.server.m3.web.dto.M3Dtos.StopRunRequest;
import com.minibrowser.server.m3.web.dto.M3Dtos.TakeoverResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** ControlService 单元测试：停止 / 接管 / 归还 / 确认门的契约状态机与 M2 失败传播。 */
class ControlServiceTest {

    private AgentRunRepository runRepo;
    private RunFinisher finisher;
    private RunRegistry registry;
    private SessionClient sessionClient;
    private RunCredentials credentials;
    private RunEventWriter writer;
    private M3Properties properties;
    private RecordingTransactionManager tx;
    private ControlService service;

    @BeforeEach
    void setUp() {
        runRepo = mock(AgentRunRepository.class);
        finisher = mock(RunFinisher.class);
        registry = mock(RunRegistry.class);
        when(registry.stateLock("r1")).thenReturn(new Object());
        sessionClient = mock(SessionClient.class);
        credentials = mock(RunCredentials.class);
        writer = mock(RunEventWriter.class);
        properties = new M3Properties();
        tx = new RecordingTransactionManager();
        service = new ControlService(runRepo, finisher, registry, sessionClient, credentials, writer, properties, tx);
    }

    /** 记录事务 begin/commit/rollback 的轻量 PlatformTransactionManager：不依赖数据库即可断言本地提交的原子边界。 */
    private static final class RecordingTransactionManager implements PlatformTransactionManager {
        int begun;
        int commits;
        int rollbacks;
        final List<String> journal = new ArrayList<>();

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            begun++;
            journal.add("tx:begin");
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            commits++;
            journal.add("tx:commit");
        }

        @Override
        public void rollback(TransactionStatus status) {
            rollbacks++;
            journal.add("tx:rollback");
        }
    }

    private static AgentRunEntity run(String status, String sessionId, int cv, int rejects) {
        AgentRunEntity run = new AgentRunEntity();
        run.setId("r1");
        run.setProjectId("p1");
        run.setTaskId("t1");
        run.setStatus(status);
        run.setSessionId(sessionId);
        run.setControlVersion(cv);
        run.setRejectCount(rejects);
        run.setStepsUsed(2);
        return run;
    }

    private void givenRun(AgentRunEntity run) {
        when(runRepo.findByIdAndProjectId("r1", "p1")).thenReturn(Optional.of(run));
        when(runRepo.findForUpdate("r1")).thenReturn(Optional.of(run));
        when(runRepo.pendingConfirmSeq("r1")).thenReturn(9);
        when(runRepo.confirmPayload("r1", 9)).thenReturn(Optional.of("{}"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "{\"manualOnly\":true}", "{\"blockingDialog\":{\"kind\":\"prompt\"}}", "{\"manualOnly\":null}", "{",
            "{\"truncated\":true}", "{\"serializeError\":true}", "{\"raw\":\"bad\"}"
    })
    void unsupportedOrManualConfirmMustNotReleaseControl(String payload) {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(runRepo.confirmPayload("r1", 9)).thenReturn(Optional.of(payload));
        status409("session-state-conflict",
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 2, 9)));
        verifyNoInteractions(sessionClient, writer);
    }

    @Test
    void strictModeRequiresAnExplicitSequenceBeforeTransfer() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        properties.setRequireConfirmSeq(true);
        status409("session-state-conflict",
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 2)));
        org.mockito.Mockito.verifyNoInteractions(sessionClient);
    }

    private static M3ApiException status409(String code, Runnable call) {
        M3ApiException ex = assertThrows(M3ApiException.class, call::run);
        assertEquals(409, ex.getStatus());
        assertEquals(code, ex.getCode());
        return ex;
    }

    // ------------------------------------------------------------------ stop

    @Test
    void stopTerminalRunConflicts() {
        givenRun(run("SUCCEEDED", "s1", 1, 0));
        status409("session-state-conflict", () -> service.stop("p1", "r1", new StopRunRequest("user")));
        verify(finisher, never()).stopRun(anyString(), anyString(), any());
    }

    @Test
    void stopInvalidReasonRejected() {
        givenRun(run("RUNNING", "s1", 1, 0));
        M3ApiException ex = assertThrows(M3ApiException.class,
                () -> service.stop("p1", "r1", new StopRunRequest("because")));
        assertEquals(400, ex.getStatus());
        assertEquals("invalid-argument", ex.getCode());
    }

    @Test
    void stopRunningRunDelegatesAndReportsAsyncPending() {
        AgentRunEntity run = run("RUNNING", "s1", 1, 0);
        givenRun(run);
        when(registry.isBusy("r1")).thenReturn(true);
        when(finisher.stopRun("r1", "user", Actor.HUMAN)).thenAnswer(inv -> {
            run.setStatus("STOPPED");
            return true;
        });
        when(runRepo.findById("r1")).thenReturn(Optional.of(run));

        RunStatusResponse resp = service.stop("p1", "r1", new StopRunRequest("user"));

        assertEquals(RunStatus.STOPPED, resp.status());
        assertEquals(1, resp.controlVersion());
        assertTrue(resp.asyncPending());
    }

    @Test
    void stopReturnsConflictWhenFinisherCasLost() {
        givenRun(run("RUNNING", "s1", 1, 0));
        when(finisher.stopRun("r1", "user", Actor.HUMAN)).thenReturn(false);
        status409("session-state-conflict", () -> service.stop("p1", "r1", new StopRunRequest("user")));
    }

    // ------------------------------------------------------------------ takeover

    @Test
    void takeoverRunningTransfersControlToHuman() {
        givenRun(run("RUNNING", "s1", 3, 0));
        when(runRepo.casControl("r1", "RUNNING", "WAITING_HUMAN", 3, 3)).thenReturn(1);
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(true);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));

        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 4)).thenReturn(1);
        TakeoverResponse resp = service.takeover("p1", "bearer", "r1");

        assertEquals(RunStatus.WAITING_HUMAN, resp.status());
        assertEquals(4, resp.controlVersion());
        assertEquals("s1", resp.sessionId());
        assertEquals("/ws/sessions/s1/frames", resp.frameWsUrl());
        verify(registry).releaseTakeover("r1");
        verify(writer).append(eq("r1"), eq(com.minibrowser.server.m3.model.RunEventType.HUMAN_TAKEOVER),
                eq(Actor.HUMAN), eq(null), eq(null), eq(RunStatus.WAITING_HUMAN), eq(null), eq(null), eq(null), any());
    }

    @Test
    void stopWinsWhileM2IsReturningTheNewVersion() {
        givenRun(run("RUNNING", "s1", 3, 0));
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(true);
        when(runRepo.casControl("r1", "RUNNING", "WAITING_HUMAN", 3, 3)).thenReturn(1);
        when(sessionClient.transferControl("s1", "p1", "bearer", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 4)).thenReturn(0);
        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));
        verify(registry).releaseTakeover("r1");
        org.mockito.Mockito.verifyNoInteractions(writer);
    }

    @Test
    void takeoverRejectsNonRunning() {
        givenRun(run("WAITING_HUMAN", "s1", 3, 0));
        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));
        verify(sessionClient, never()).transferControl(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    void takeoverRejectsWhenSessionNotYetCreated() {
        givenRun(run("RUNNING", null, 1, 0));
        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));
    }

    @Test
    void takeoverDoesNotChangeStateBeforeASafePoint() {
        AgentRunEntity run = run("RUNNING", "s1", 3, 0);
        givenRun(run);
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(false);

        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));
        verify(runRepo, never()).casControl(anyString(), anyString(), anyString(), anyInt(), anyInt());
        verify(sessionClient, never()).transferControl(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    void takeoverMapsM2VersionConflictToSessionVersionConflict() {
        givenRun(run("RUNNING", "s1", 3, 0));
        when(runRepo.casControl("r1", "RUNNING", "WAITING_HUMAN", 3, 3)).thenReturn(1);
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(true);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "stale"));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 3, 3)).thenReturn(1);

        status409("session-version-conflict", () -> service.takeover("p1", "bearer", "r1"));
        verify(runRepo).casControl("r1", "WAITING_HUMAN", "RUNNING", 3, 3);
    }

    @Test
    void takeoverWaitingConfirmMovesLocallyWithoutCallingM2() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2)).thenReturn(1);

        TakeoverResponse resp = service.takeover("p1", "bearer", "r1");

        assertEquals(RunStatus.WAITING_HUMAN, resp.status());
        assertEquals(2, resp.controlVersion());
        assertEquals("s1", resp.sessionId());
        assertEquals("/ws/sessions/s1/frames", resp.frameWsUrl());
        // 锁内重读：外层分流一次 + 锁内一次；只做一次本地 CAS，版本保持不变。
        verify(runRepo, times(2)).findByIdAndProjectId("r1", "p1");
        verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2);
        verify(runRepo, times(1)).casControl(anyString(), anyString(), anyString(), anyInt(), anyInt());
        verify(registry).stateLock("r1");
        verify(registry, never()).reserveTakeover(anyString(), anyLong());
        verify(registry, never()).releaseTakeover(anyString());
        verifyNoInteractions(sessionClient, finisher);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(writer).append(eq("r1"), eq(RunEventType.HUMAN_TAKEOVER), eq(Actor.HUMAN), eq(null), eq(null),
                eq(RunStatus.WAITING_HUMAN), eq(null), eq(null), eq(null), payload.capture());
        assertEquals("HUMAN", payload.getValue().get("holder"));
        assertEquals(2, payload.getValue().get("controlVersion"));
        assertEquals(2, payload.getValue().size());
        // 确认门接管只写 human.takeover，不写 confirm.resolved。
        verify(writer, times(1)).append(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(writer, never()).append(anyString(), eq(RunEventType.CONFIRM_RESOLVED), any(), any(), any(), any(),
                any(), any(), any(), any());
    }

    @Test
    void takeoverWaitingConfirmRejectsMissingOrBlankSession() {
        givenRun(run("WAITING_CONFIRM", null, 2, 0));
        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));
        givenRun(run("WAITING_CONFIRM", "   ", 2, 0));
        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));

        verify(runRepo, never()).casControl(anyString(), anyString(), anyString(), anyInt(), anyInt());
        verifyNoInteractions(writer, sessionClient);
        verify(registry, never()).reserveTakeover(anyString(), anyLong());
        verify(registry, never()).releaseTakeover(anyString());
    }

    @Test
    void takeoverWaitingConfirmCasLostToConcurrentConfirmOrStop() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2)).thenReturn(0);

        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));

        verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2);
        verifyNoInteractions(writer, sessionClient);
        verify(registry, never()).reserveTakeover(anyString(), anyLong());
        verify(registry, never()).releaseTakeover(anyString());
    }

    @Test
    void takeoverWaitingConfirmRejectsWhenStateChangedBeforeLock() {
        AgentRunEntity stale = run("WAITING_CONFIRM", "s1", 2, 0);
        AgentRunEntity fresh = run("RUNNING", "s1", 3, 0);
        when(runRepo.findByIdAndProjectId("r1", "p1")).thenReturn(Optional.of(stale), Optional.of(fresh));

        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));

        verify(runRepo, never()).casControl(anyString(), anyString(), anyString(), anyInt(), anyInt());
        verifyNoInteractions(writer, sessionClient);
        verify(registry, never()).reserveTakeover(anyString(), anyLong());
        verify(registry, never()).releaseTakeover(anyString());
    }

    @Test
    void takeoverRunningRejectsWhenStateChangedToWaitingConfirmWhileWaitingForSafePoint() {
        AgentRunEntity stale = run("RUNNING", "s1", 1, 0);
        AgentRunEntity fresh = run("WAITING_CONFIRM", "s1", 2, 0);
        when(runRepo.findByIdAndProjectId("r1", "p1")).thenReturn(Optional.of(stale), Optional.of(fresh));
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(true);

        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));

        verify(runRepo, never()).casControl(anyString(), anyString(), anyString(), anyInt(), anyInt());
        verifyNoInteractions(writer, sessionClient);
        verify(registry).releaseTakeover("r1");
    }

    @Test
    void takeoverRejectsOtherNonTakeoverStates() {
        for (String status : new String[]{"WAITING_HUMAN", "FAILED", "STOPPED", "SUCCEEDED", "WAITING_CONFIG"}) {
            givenRun(run(status, "s1", 3, 0));
            M3ApiException ex = status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));
            assertTrue(ex.getMessage() != null && !ex.getMessage().isBlank());
        }
        verify(runRepo, never()).casControl(anyString(), anyString(), anyString(), anyInt(), anyInt());
        verifyNoInteractions(writer, sessionClient);
        verify(registry, never()).reserveTakeover(anyString(), anyLong());
        verify(registry, never()).releaseTakeover(anyString());
    }

    @Test
    void takeoverMissingRunReturns404() {
        when(runRepo.findByIdAndProjectId("r1", "p1")).thenReturn(Optional.empty());
        M3ApiException ex = assertThrows(M3ApiException.class, () -> service.takeover("p1", "bearer", "r1"));
        assertEquals(404, ex.getStatus());
        assertEquals("run-not-found", ex.getCode());
        verifyNoInteractions(writer, sessionClient);
    }

    @Test
    void takeoverWaitingConfirmThenReturnHandsBackToAgentWithUnchangedVersion() {
        AgentRunEntity run = run("WAITING_CONFIRM", "s1", 2, 0);
        givenRun(run);
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2)).thenAnswer(inv -> {
            run.setStatus("WAITING_HUMAN");
            return 1;
        });
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 2, 3)).thenReturn(1);

        TakeoverResponse takeover = service.takeover("p1", "bearer", "r1");
        assertEquals(RunStatus.WAITING_HUMAN, takeover.status());
        assertEquals(2, takeover.controlVersion());
        verifyNoInteractions(sessionClient);

        RunStatusResponse returned = service.returnControl("p1", "bearer", "r1");
        assertEquals(RunStatus.RUNNING, returned.status());
        assertEquals(3, returned.controlVersion());
        verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "user_release", 2);
        verify(registry).wake("r1");
    }

    @Test
    void returnAfterConfirmGateTakeoverMapsM2ConflictAndKeepsWaitingHuman() {
        AgentRunEntity run = run("WAITING_CONFIRM", "s1", 2, 0);
        givenRun(run);
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2)).thenAnswer(inv -> {
            run.setStatus("WAITING_HUMAN");
            return 1;
        });
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 2))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "stale"));

        TakeoverResponse takeover = service.takeover("p1", "bearer", "r1");
        assertEquals(RunStatus.WAITING_HUMAN, takeover.status());
        assertEquals(2, takeover.controlVersion());

        status409("session-version-conflict", () -> service.returnControl("p1", "bearer", "r1"));

        assertEquals("WAITING_HUMAN", run.getStatus());
        verify(runRepo, never()).casControl(eq("r1"), eq("WAITING_HUMAN"), eq("RUNNING"), anyInt(), anyInt());
        verify(registry, never()).wake("r1");
    }

    @Test
    void returnAfterConfirmGateTakeoverKeepsWaitingHumanWhenM2Errors() {
        AgentRunEntity run = run("WAITING_CONFIRM", "s1", 2, 0);
        givenRun(run);
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2)).thenAnswer(inv -> {
            run.setStatus("WAITING_HUMAN");
            return 1;
        });
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 2))
                .thenThrow(new IllegalStateException("m2 down"));

        TakeoverResponse takeover = service.takeover("p1", "bearer", "r1");
        assertEquals(RunStatus.WAITING_HUMAN, takeover.status());

        M3ApiException ex = assertThrows(M3ApiException.class, () -> service.returnControl("p1", "bearer", "r1"));
        assertEquals(500, ex.getStatus());
        assertEquals("internal", ex.getCode());

        assertEquals("WAITING_HUMAN", run.getStatus());
        verify(runRepo, never()).casControl(eq("r1"), eq("WAITING_HUMAN"), eq("RUNNING"), anyInt(), anyInt());
        verify(registry, never()).wake("r1");
    }

    @Test
    void stopAfterConfirmGateTakeoverStopsRunAndReturnThenConflicts() {
        AgentRunEntity run = run("WAITING_CONFIRM", "s1", 2, 0);
        givenRun(run);
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2)).thenAnswer(inv -> {
            run.setStatus("WAITING_HUMAN");
            return 1;
        });
        TakeoverResponse takeover = service.takeover("p1", "bearer", "r1");
        assertEquals(RunStatus.WAITING_HUMAN, takeover.status());

        when(finisher.stopRun("r1", "user", Actor.HUMAN)).thenAnswer(inv -> {
            run.setStatus("STOPPED");
            return true;
        });
        when(runRepo.findById("r1")).thenReturn(Optional.of(run));

        RunStatusResponse stopped = service.stop("p1", "r1", new StopRunRequest("user"));
        assertEquals(RunStatus.STOPPED, stopped.status());
        assertEquals(2, stopped.controlVersion());

        status409("session-state-conflict", () -> service.returnControl("p1", "bearer", "r1"));
        verifyNoInteractions(sessionClient);
        verify(registry, never()).wake("r1");
    }

    // ------------------------------------------------------------------ return

    @Test
    void returnTransfersBackToAgentAndWakesLoop() {
        givenRun(run("WAITING_HUMAN", "s1", 4, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5)).thenReturn(1);

        RunStatusResponse resp = service.returnControl("p1", "bearer", "r1");

        assertEquals(RunStatus.RUNNING, resp.status());
        assertEquals(5, resp.controlVersion());
        verify(registry).wake("r1");
    }

    @Test
    void returnRejectsWhenNotWaitingHuman() {
        givenRun(run("RUNNING", "s1", 4, 0));
        status409("session-state-conflict", () -> service.returnControl("p1", "bearer", "r1"));
        verify(sessionClient, never()).transferControl(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt());
    }

    // ------------------------------------------------------------------ confirm

    @Test
    void confirmRejectRequiresNoteAndVersion() {
        M3ApiException missingNote = assertThrows(M3ApiException.class,
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("reject", " ", 2)));
        assertEquals(400, missingNote.getStatus());
        M3ApiException missingVersion = assertThrows(M3ApiException.class,
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, null)));
        assertEquals(400, missingVersion.getStatus());
        M3ApiException badDecision = assertThrows(M3ApiException.class,
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("maybe", null, 2)));
        assertEquals(400, badDecision.getStatus());
    }

    @Test
    void confirmRejectsWhenRunNotWaitingConfirm() {
        givenRun(run("RUNNING", "s1", 2, 0));
        status409("session-state-conflict",
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 2)));
    }

    @Test
    void confirmRejectsAfterHumanTookOverFromConfirmGate() {
        givenRun(run("WAITING_HUMAN", "s1", 2, 0));
        status409("session-state-conflict",
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 2)));
        verifyNoInteractions(sessionClient, writer);
    }

    @Test
    void confirmRejectsStaleControlVersionWithoutCallingM2() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        status409("session-version-conflict",
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 1)));
        verify(sessionClient, never()).transferControl(anyString(), anyString(), anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    void confirmApproveTransfersToAgentAndResumesRunning() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "RUNNING", 2, 3)).thenReturn(1);

        ConfirmResponse resp = service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 2));

        assertEquals(RunStatus.RUNNING, resp.status());
        assertEquals(0, resp.rejectCount());
        verify(registry).wake("r1");
    }

    @Test
    void confirmRejectBelowMaxCountsAndFeedsNoteBack() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        AgentRunEntity fresh = run("RUNNING", "s1", 3, 1);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "RUNNING", 2, 3)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(fresh));

        ConfirmResponse resp = service.confirm("p1", "bearer", "r1", new ConfirmRequest("reject", "按钮点错了", 2));

        assertEquals(RunStatus.RUNNING, resp.status());
        assertEquals(1, resp.rejectCount());
        verify(registry).setConfirmNote("r1", "按钮点错了");
        verify(registry).wake("r1");
        verify(finisher, never()).finishRejectedTwice(anyString());
    }

    @Test
    void confirmSecondRejectFinishesFailed() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 1));
        AgentRunEntity fresh = run("FAILED", "s1", 3, 2);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "FAILED", 2, 3)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(fresh));

        ConfirmResponse resp = service.confirm("p1", "bearer", "r1", new ConfirmRequest("reject", "还是不对", 2));

        assertEquals(RunStatus.FAILED, resp.status());
        assertEquals(2, resp.rejectCount());
        verify(finisher).finishRejectedTwice("r1");
        verify(registry, never()).wake("r1");
    }

    @Test
    void confirmWithoutRunReturns404() {
        when(runRepo.findByIdAndProjectId("r1", "p1")).thenReturn(Optional.empty());
        M3ApiException ex = assertThrows(M3ApiException.class,
                () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 2)));
        assertEquals(404, ex.getStatus());
        assertEquals("run-not-found", ex.getCode());
    }

    // ------------------------------------------------------------------ 事务边界 / 事件失败 / M2 补偿 / 并发

    @Test
    void takeoverFromConfirmWritesCasAndEventInOneCommittedTransaction() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2)).thenReturn(1);

        TakeoverResponse resp = service.takeover("p1", "bearer", "r1");

        assertEquals(RunStatus.WAITING_HUMAN, resp.status());
        assertEquals(1, tx.begun);
        assertEquals(1, tx.commits);
        assertEquals(0, tx.rollbacks);
        assertEquals(List.of("tx:begin", "tx:commit"), tx.journal);
        InOrder order = inOrder(runRepo, writer);
        order.verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2);
        order.verify(writer).append(eq("r1"), eq(RunEventType.HUMAN_TAKEOVER), eq(Actor.HUMAN), eq(null), eq(null),
                eq(RunStatus.WAITING_HUMAN), eq(null), eq(null), eq(null), any());
        verifyNoInteractions(sessionClient, finisher);
        verify(registry, never()).wake(anyString());
    }

    @Test
    void takeoverFromConfirmEventFailureRollsBackWholeTransactionAndPropagates() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2)).thenReturn(1);
        doThrow(new IllegalStateException("event store down")).when(writer)
                .append(eq("r1"), eq(RunEventType.HUMAN_TAKEOVER), any(), any(), any(), any(), any(), any(), any(), any());

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.takeover("p1", "bearer", "r1"));

        assertEquals("event store down", ex.getMessage());
        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        assertEquals(List.of("tx:begin", "tx:rollback"), tx.journal);
        verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_HUMAN", 2, 2);
        verify(writer, times(1)).append(eq("r1"), eq(RunEventType.HUMAN_TAKEOVER), any(), any(), any(), any(),
                any(), any(), any(), any());
        verifyNoInteractions(sessionClient, finisher);
        verify(registry, never()).wake(anyString());
    }

    @Test
    void stopWaitsForInFlightReturnControlBeforeFinalizing() throws Exception {
        AtomicReference<AgentRunEntity> row = new AtomicReference<>(run("WAITING_HUMAN", "s1", 4, 0));
        when(runRepo.findByIdAndProjectId("r1", "p1")).thenAnswer(inv -> Optional.ofNullable(row.get()));
        when(runRepo.findById("r1")).thenAnswer(inv -> Optional.ofNullable(row.get()));
        when(runRepo.casControl(anyString(), anyString(), anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            synchronized (row) {
                AgentRunEntity r = row.get();
                if (r == null || !r.getStatus().equals(inv.getArgument(1)) || r.getControlVersion() == null
                        || r.getControlVersion() != (int) inv.getArgument(3)) {
                    return 0;
                }
                r.setStatus(inv.getArgument(2));
                r.setControlVersion(inv.getArgument(4));
                return 1;
            }
        });
        when(finisher.stopRun("r1", "user", Actor.HUMAN)).thenAnswer(inv -> {
            synchronized (row) {
                row.get().setStatus("STOPPED");
                return true;
            }
        });
        when(credentials.get("r1")).thenReturn("tok");
        CountDownLatch m2Entered = new CountDownLatch(1);
        CountDownLatch releaseM2 = new CountDownLatch(1);
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4)).thenAnswer(inv -> {
            m2Entered.countDown();
            assertTrue(releaseM2.await(5, TimeUnit.SECONDS));
            return new ControlInfo("AGENT", 5, 1L);
        });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<RunStatusResponse> returned = pool.submit(() -> service.returnControl("p1", "bearer", "r1"));
            assertTrue(m2Entered.await(5, TimeUnit.SECONDS));
            Future<RunStatusResponse> stopped = pool.submit(() -> service.stop("p1", "r1", new StopRunRequest("user")));
            Thread.sleep(250);
            assertFalse(stopped.isDone(), "stop 必须等待在途 returnControl 完成 M2 转移与本地提交");
            verify(finisher, never()).stopRun(anyString(), anyString(), any());

            releaseM2.countDown();
            RunStatusResponse returnedResp = returned.get(5, TimeUnit.SECONDS);
            RunStatusResponse stoppedResp = stopped.get(5, TimeUnit.SECONDS);
            assertEquals(RunStatus.RUNNING, returnedResp.status());
            assertEquals(5, returnedResp.controlVersion());
            assertEquals(RunStatus.STOPPED, stoppedResp.status());
            assertEquals(5, stoppedResp.controlVersion());
        } finally {
            releaseM2.countDown();
            pool.shutdownNow();
        }
        InOrder order = inOrder(sessionClient, writer, registry, finisher);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "user_release", 4);
        order.verify(writer).append(eq("r1"), eq(RunEventType.HUMAN_RETURN), any(), any(), any(), any(), any(), any(),
                any(), any());
        order.verify(registry).wake("r1");
        order.verify(finisher).stopRun("r1", "user", Actor.HUMAN);
        verify(sessionClient, times(1)).transferControl(anyString(), anyString(), anyString(), anyString(), anyString(),
                anyInt());
        assertEquals(1, tx.begun);
        assertEquals(1, tx.commits);
        assertEquals(0, tx.rollbacks);
    }

    @Test
    void takeoverRunningLocalCasFailureCompensatesBackToAgentAndRestoresRunning() {
        givenRun(run("RUNNING", "s1", 3, 0));
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(true);
        when(credentials.get("r1")).thenReturn("tok");
        when(runRepo.casControl("r1", "RUNNING", "WAITING_HUMAN", 3, 3)).thenReturn(1);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 4)).thenReturn(0);
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 3, 5)).thenReturn(1);

        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));

        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        InOrder order = inOrder(runRepo, sessionClient, registry);
        order.verify(runRepo).casControl("r1", "RUNNING", "WAITING_HUMAN", 3, 3);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 4);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "user_release", 4);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "RUNNING", 3, 5);
        order.verify(registry).wake("r1");
        verify(registry).releaseTakeover("r1");
        verifyNoInteractions(writer);
    }

    @Test
    void takeoverRunningEventFailureRollsBackAndCompensatesBackToAgent() {
        givenRun(run("RUNNING", "s1", 3, 0));
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(true);
        when(credentials.get("r1")).thenReturn("tok");
        when(runRepo.casControl("r1", "RUNNING", "WAITING_HUMAN", 3, 3)).thenReturn(1);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 4)).thenReturn(1);
        doThrow(new IllegalStateException("takeover event failed")).when(writer)
                .append(eq("r1"), eq(RunEventType.HUMAN_TAKEOVER), any(), any(), any(), any(), any(), any(), any(), any());
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 3, 5)).thenReturn(1);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.takeover("p1", "bearer", "r1"));

        assertEquals("takeover event failed", ex.getMessage());
        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        InOrder order = inOrder(runRepo, sessionClient, writer, registry);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 4);
        order.verify(writer).append(eq("r1"), eq(RunEventType.HUMAN_TAKEOVER), any(), any(), any(), any(), any(),
                any(), any(), any());
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "user_release", 4);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "RUNNING", 3, 5);
        order.verify(registry).wake("r1");
        verify(registry).releaseTakeover("r1");
    }

    @Test
    void takeoverRunningCompensationFailureOnlyRealignsMirrorAndNeverWakes() {
        givenRun(run("RUNNING", "s1", 3, 0));
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(true);
        when(credentials.get("r1")).thenReturn("tok");
        when(runRepo.casControl("r1", "RUNNING", "WAITING_HUMAN", 3, 3)).thenReturn(1);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 4)).thenReturn(0, 1);
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "already moved"));

        M3ApiException ex = status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));

        assertEquals("接管期间运行状态已变化，请刷新后重试", ex.getMessage());
        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        InOrder order = inOrder(sessionClient, runRepo);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "user_release", 4);
        // 补偿失败：M2 仍在 HUMAN/4，本地保持 WAITING_HUMAN 只把镜像从 3 对齐到 4（不再调用 M2、不唤醒）。
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 4);
        verify(runRepo, never()).casControl(eq("r1"), eq("WAITING_HUMAN"), eq("RUNNING"), anyInt(), anyInt());
        verify(registry, never()).wake(anyString());
        verify(registry).releaseTakeover("r1");
        verifyNoInteractions(writer);
    }

    @Test
    void takeoverRunningNoOpM2DoesNotCompensateAndRestoresRunningLocally() {
        givenRun(run("RUNNING", "s1", 3, 0));
        when(registry.reserveTakeover("r1", 3000L)).thenReturn(true);
        when(credentials.get("r1")).thenReturn("tok");
        when(runRepo.casControl("r1", "RUNNING", "WAITING_HUMAN", 3, 3)).thenReturn(1);
        // M2 已是 HUMAN：transferControl 为 no-op，不递增版本；本地最终 CAS 失败时不应反向补偿。
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 3, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 3, 3)).thenReturn(0);
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 3, 3)).thenReturn(1);

        status409("session-state-conflict", () -> service.takeover("p1", "bearer", "r1"));

        verify(sessionClient, times(1)).transferControl(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyInt());
        verify(runRepo).casControl("r1", "WAITING_HUMAN", "RUNNING", 3, 3);
        verify(registry).wake("r1");
        verify(registry).releaseTakeover("r1");
        assertEquals(1, tx.rollbacks);
    }

    @Test
    void returnControlCommitsCasAndEventBeforeWakingLoop() {
        givenRun(run("WAITING_HUMAN", "s1", 4, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5)).thenReturn(1);
        doAnswer(inv -> {
            tx.journal.add("wake:" + inv.getArgument(0));
            return null;
        }).when(registry).wake(anyString());

        RunStatusResponse resp = service.returnControl("p1", "bearer", "r1");

        assertEquals(RunStatus.RUNNING, resp.status());
        assertEquals(5, resp.controlVersion());
        assertEquals(List.of("tx:begin", "tx:commit", "wake:r1"), tx.journal);
        InOrder order = inOrder(sessionClient, runRepo, writer, registry);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "user_release", 4);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5);
        order.verify(writer).append(eq("r1"), eq(RunEventType.HUMAN_RETURN), eq(Actor.HUMAN), eq(null), eq(null),
                eq(RunStatus.RUNNING), eq(null), eq(null), eq(null), any());
        order.verify(registry).wake("r1");
    }

    @Test
    void returnControlLocalCasFailureCompensatesM2BackToHumanAndRealignsMirror() {
        givenRun(run("WAITING_HUMAN", "s1", 4, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5)).thenReturn(0);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 5))
                .thenReturn(new ControlInfo("HUMAN", 6, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 4, 6)).thenReturn(1);

        status409("session-state-conflict", () -> service.returnControl("p1", "bearer", "r1"));

        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        InOrder order = inOrder(runRepo, sessionClient);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "user_release", 4);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 5);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 4, 6);
        // 本地状态没有被补偿逻辑改回 RUNNING（只允许原已失败的那次 4→5 CAS 尝试）。
        verify(runRepo, never()).casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 6);
        verify(runRepo, never()).casControl(eq("r1"), eq("WAITING_HUMAN"), eq("RUNNING"), eq(6), anyInt());
        verifyNoInteractions(writer, finisher);
        verify(registry, never()).wake(anyString());
    }

    @Test
    void returnControlEventFailureRollsBackAndCompensatesM2() {
        givenRun(run("WAITING_HUMAN", "s1", 4, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5)).thenReturn(1);
        doThrow(new IllegalStateException("human.return write failed")).when(writer)
                .append(eq("r1"), eq(RunEventType.HUMAN_RETURN), any(), any(), any(), any(), any(), any(), any(), any());
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 5))
                .thenReturn(new ControlInfo("HUMAN", 6, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 4, 6)).thenReturn(1);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.returnControl("p1", "bearer", "r1"));

        assertEquals("human.return write failed", ex.getMessage());
        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        InOrder order = inOrder(runRepo, writer, sessionClient);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5);
        order.verify(writer).append(eq("r1"), eq(RunEventType.HUMAN_RETURN), any(), any(), any(), any(), any(), any(),
                any(), any());
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 5);
        order.verify(runRepo).casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 4, 6);
        verify(registry, never()).wake(anyString());
    }

    @Test
    void returnControlPreservesOriginalConflictWhenCompensationThrows() {
        givenRun(run("WAITING_HUMAN", "s1", 4, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5)).thenReturn(0);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 5))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "control moved again"));

        M3ApiException ex = status409("session-state-conflict", () -> service.returnControl("p1", "bearer", "r1"));

        assertEquals("运行状态已变化，请刷新后重试", ex.getMessage());
        verify(runRepo, never()).casControl(eq("r1"), eq("WAITING_HUMAN"), eq("WAITING_HUMAN"), anyInt(), anyInt());
        // 补偿失败时不改写本地状态：唯一的 WAITING_HUMAN→RUNNING 尝试是最初那次 CAS（4→5）。
        verify(runRepo, times(1)).casControl(eq("r1"), eq("WAITING_HUMAN"), eq("RUNNING"), anyInt(), anyInt());
        verify(runRepo, never()).casControl(eq("r1"), eq("WAITING_HUMAN"), eq("RUNNING"), eq(4), eq(6));
        verify(registry, never()).wake(anyString());
        verifyNoInteractions(writer);
        assertEquals(1, tx.rollbacks);
    }

    @Test
    void returnWriteAndCompensationWriteFailuresReconcileWithoutResumingAgent() {
        givenRun(run("WAITING_HUMAN", "s1", 4, 0));
        when(sessionClient.transferControl("s1", "p1", "bearer", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5)).thenReturn(1);
        doThrow(new IllegalStateException("event failed")).when(writer).append(eq("r1"),
                eq(RunEventType.HUMAN_RETURN), any(), any(), any(), any(), any(), any(), any(), any());
        when(sessionClient.transferControl("s1", "p1", "bearer", "HUMAN", "user_takeover", 5))
                .thenReturn(new ControlInfo("HUMAN", 6, 2L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "WAITING_HUMAN", 4, 6))
                .thenThrow(new IllegalStateException("database unavailable"));
        when(sessionClient.getSession("s1", "p1", "bearer"))
                .thenReturn(new SessionStatusInfo("READY", new ControlInfo("HUMAN", 6, 2L)));
        var error = assertThrows(IllegalStateException.class, () -> service.returnControl("p1", "bearer", "r1"));
        assertEquals("event failed", error.getMessage());
        verify(runRepo).alignWaitingControl("r1", "p1", "s1", "WAITING_HUMAN", 4, 6);
        verify(registry, never()).wake(anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"return", "approve", "reject"})
    void expiredSessionEndsWaitingInsteadOfReturningInternalError(String action) {
        boolean returning = action.equals("return");
        givenRun(run(returning ? "WAITING_HUMAN" : "WAITING_CONFIRM", "s1", 4, 0));
        when(sessionClient.transferControl(eq("s1"), eq("p1"), anyString(), eq("AGENT"), anyString(), eq(4)))
                .thenThrow(new M3ClientException(404, "session-not-found", "expired"));
        status409("session-state-conflict", () -> {
            if (returning) service.returnControl("p1", "bearer", "r1");
            else service.confirm("p1", "bearer", "r1", new ConfirmRequest(action, "note", 4, 9));
        });
        verify(finisher).finishFailed(eq("r1"), eq(RunFailReason.SESSION_EXPIRED), anyString());
        verifyNoInteractions(writer);
        verify(registry, never()).wake(anyString());
    }

    @Test
    void stateConflictIsNotNecessarilyExpired() {
        givenRun(run("WAITING_CONFIRM", "s1", 4, 0));
        when(sessionClient.transferControl("s1", "p1", "bearer", "AGENT", "agent_handover", 4))
                .thenThrow(new M3ClientException(409, "session-state-conflict", "busy"));
        when(sessionClient.getSession("s1", "p1", "bearer"))
                .thenReturn(new SessionStatusInfo("READY", new ControlInfo("HUMAN", 4, 0L)))
                .thenThrow(new M3ClientException(404, "session-not-found", "expired"));
        Runnable confirm = () -> service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 4, 9));
        status409("session-state-conflict", confirm);
        verifyNoInteractions(finisher);
        status409("session-state-conflict", confirm);
        verify(finisher).finishFailed(eq("r1"), eq(RunFailReason.SESSION_EXPIRED), anyString());
        verifyNoInteractions(writer);
    }

    @Test
    void explicitReturnAfterAutoReleaseCommitsOnceAndWakesAfterCommit() {
        var waiting = run("WAITING_HUMAN", "s1", 4, 0);
        givenRun(waiting);
        when(sessionClient.transferControl("s1", "p1", "bearer", "AGENT", "user_release", 4))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "moved"));
        when(sessionClient.getSession("s1", "p1", "bearer"))
                .thenReturn(new SessionStatusInfo("READY", new ControlInfo("AGENT", 5, 1L)));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5)).thenAnswer(inv -> {
            waiting.setStatus("RUNNING");
            return 1;
        });
        assertEquals(5, service.returnControl("p1", "bearer", "r1").controlVersion());
        status409("session-state-conflict", () -> service.returnControl("p1", "bearer", "r1"));
        assertEquals(1, tx.commits);
        verify(registry).wake("r1");
        verify(writer).append(eq("r1"), eq(RunEventType.HUMAN_RETURN), eq(Actor.HUMAN), any(), any(),
                eq(RunStatus.RUNNING), any(), any(), any(), any());
    }

    @Test
    void autoReleaseDoesNotBypassPendingSequenceOrTurnRejectionIntoApproval() {
        givenRun(run("WAITING_CONFIRM", "s1", 4, 0));
        when(sessionClient.transferControl("s1", "p1", "bearer", "AGENT", "agent_handover", 4))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "moved"));
        when(sessionClient.getSession("s1", "p1", "bearer"))
                .thenReturn(new SessionStatusInfo("READY", new ControlInfo("AGENT", 5, 1L)));
        status409("session-state-conflict", () ->
                service.confirm("p1", "bearer", "r1", new ConfirmRequest("approve", null, 4, 8)));
        verifyNoInteractions(sessionClient);
        when(runRepo.casConfirmReject("r1", "RUNNING", 4, 5)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(run("RUNNING", "s1", 5, 1)));
        assertEquals(1, service.confirm("p1", "bearer", "r1", new ConfirmRequest("reject", "edit", 4, 9)).rejectCount());
        verify(runRepo).casConfirmReject("r1", "RUNNING", 4, 5);
        verify(registry).wake("r1");
    }

    @Test
    void conflictNeverAdoptsSkippedVersionsOrStoppedOrOlderControl() {
        givenRun(run("WAITING_HUMAN", "s1", 4, 0));
        when(sessionClient.transferControl("s1", "p1", "bearer", "AGENT", "user_release", 4))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "stale"));
        when(sessionClient.getSession("s1", "p1", "bearer"))
                .thenReturn(new SessionStatusInfo("READY", new ControlInfo("AGENT", 6, 1L)),
                        new SessionStatusInfo("STOPPED", new ControlInfo("HUMAN", 6, 1L)),
                        new SessionStatusInfo("READY", new ControlInfo("HUMAN", 3, 1L)))
                .thenThrow(new IllegalStateException("offline"));
        for (int i = 0; i < 4; i++) {
            status409(i == 1 ? "session-state-conflict" : "session-version-conflict",
                    () -> service.returnControl("p1", "bearer", "r1"));
        }
        verify(finisher).finishFailed(eq("r1"), eq(RunFailReason.SESSION_EXPIRED), anyString());
        verify(runRepo, never()).alignWaitingControl(any(), any(), any(), any(), anyInt(), anyInt());
        verify(registry, never()).wake(anyString());
    }

    @Test
    void returnControlSkipsMirrorRealignWhenCompensationReturnsNull() {
        givenRun(run("WAITING_HUMAN", "s1", 4, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "user_release", 4))
                .thenReturn(new ControlInfo("AGENT", 5, 1L));
        when(runRepo.casControl("r1", "WAITING_HUMAN", "RUNNING", 4, 5)).thenReturn(0);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 5)).thenReturn(null);

        status409("session-state-conflict", () -> service.returnControl("p1", "bearer", "r1"));

        verify(runRepo, never()).casControl(eq("r1"), eq("WAITING_HUMAN"), eq("WAITING_HUMAN"), anyInt(), anyInt());
        verify(registry, never()).wake(anyString());
        verifyNoInteractions(writer);
    }

    @Test
    void confirmApproveCommitsCasAndEventThenWakesAfterCommit() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "RUNNING", 2, 3)).thenReturn(1);
        doAnswer(inv -> {
            tx.journal.add("wake:" + inv.getArgument(0));
            return null;
        }).when(registry).wake(anyString());

        ConfirmResponse resp = service.confirm("p1", "bearer", "r1",
                new ConfirmRequest("approve", "确认提交", 2));

        assertEquals(RunStatus.RUNNING, resp.status());
        assertEquals(0, resp.rejectCount());
        assertEquals(List.of("tx:begin", "tx:commit", "wake:r1"), tx.journal);
        InOrder order = inOrder(runRepo, writer, registry);
        order.verify(runRepo).casControl("r1", "WAITING_CONFIRM", "RUNNING", 2, 3);
        order.verify(writer).append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), eq(Actor.HUMAN), eq(2), eq(null),
                eq(RunStatus.RUNNING), eq(null), eq(null), eq(null), any());
        order.verify(registry).wake("r1");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(writer).append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), eq(Actor.HUMAN), eq(2), eq(null),
                eq(RunStatus.RUNNING), eq(null), eq(null), eq(null), payload.capture());
        assertEquals("approve", payload.getValue().get("decision"));
        assertEquals("确认提交", payload.getValue().get("note"));
        assertEquals(0, payload.getValue().get("rejectCount"));
        verifyNoInteractions(finisher);
        verify(registry, never()).setConfirmNote(anyString(), anyString());
    }

    @Test
    void confirmApproveCasFailureCompensatesM2BackToHumanAndSkipsWake() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "RUNNING", 2, 3)).thenReturn(0);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4)).thenReturn(1);

        status409("session-state-conflict", () -> service.confirm("p1", "bearer", "r1",
                new ConfirmRequest("approve", null, 2)));

        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        InOrder order = inOrder(sessionClient, runRepo);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2);
        order.verify(runRepo).casControl("r1", "WAITING_CONFIRM", "RUNNING", 2, 3);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        order.verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4);
        verifyNoInteractions(writer, finisher);
        verify(registry, never()).wake(anyString());
    }

    @Test
    void confirmApproveEventFailureRollsBackAndCompensatesM2() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "RUNNING", 2, 3)).thenReturn(1);
        doThrow(new IllegalStateException("confirm.resolved write failed")).when(writer)
                .append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), any(), any(), any(), any(), any(), any(), any(),
                        any());
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4)).thenReturn(1);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.confirm("p1", "bearer",
                "r1", new ConfirmRequest("approve", null, 2)));

        assertEquals("confirm.resolved write failed", ex.getMessage());
        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        InOrder order = inOrder(runRepo, writer, sessionClient);
        order.verify(runRepo).casControl("r1", "WAITING_CONFIRM", "RUNNING", 2, 3);
        order.verify(writer).append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), any(), any(), any(), any(), any(),
                any(), any(), any());
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        order.verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4);
        verify(registry, never()).wake(anyString());
        verify(registry, never()).setConfirmNote(anyString(), anyString());
        verifyNoInteractions(finisher);
    }

    @Test
    void confirmApprovePreservesOriginalConflictWhenCompensationThrows() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "RUNNING", 2, 3)).thenReturn(0);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenThrow(new M3ClientException(409, "session-version-conflict", "control moved again"));

        M3ApiException ex = status409("session-state-conflict", () -> service.confirm("p1", "bearer", "r1",
                new ConfirmRequest("approve", null, 2)));

        assertEquals("运行状态已变化，请刷新后重试", ex.getMessage());
        verify(runRepo, never()).casControl(eq("r1"), eq("WAITING_CONFIRM"), eq("WAITING_CONFIRM"), anyInt(),
                anyInt());
        verifyNoInteractions(writer, finisher);
        verify(registry, never()).wake(anyString());
        verify(registry, never()).setConfirmNote(anyString(), anyString());
    }

    @Test
    void confirmRejectBelowMaxCommitsOneTransactionThenFeedsNoteAndWakes() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        AgentRunEntity fresh = run("RUNNING", "s1", 3, 1);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "RUNNING", 2, 3)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(fresh));
        doAnswer(inv -> {
            tx.journal.add("setConfirmNote:" + inv.getArgument(0) + ":" + inv.getArgument(1));
            return null;
        }).when(registry).setConfirmNote(anyString(), anyString());
        doAnswer(inv -> {
            tx.journal.add("wake:" + inv.getArgument(0));
            return null;
        }).when(registry).wake(anyString());

        ConfirmResponse resp = service.confirm("p1", "bearer", "r1",
                new ConfirmRequest("reject", "按钮点错了", 2));

        assertEquals(RunStatus.RUNNING, resp.status());
        assertEquals(1, resp.rejectCount());
        assertEquals(List.of("tx:begin", "tx:commit", "setConfirmNote:r1:按钮点错了", "wake:r1"), tx.journal);
        InOrder order = inOrder(runRepo, writer, registry);
        order.verify(runRepo).casConfirmReject("r1", "RUNNING", 2, 3);
        order.verify(writer).append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), eq(Actor.HUMAN), eq(2), eq(null),
                eq(RunStatus.RUNNING), eq(null), eq(null), eq(null), any());
        order.verify(registry).setConfirmNote("r1", "按钮点错了");
        order.verify(registry).wake("r1");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(writer).append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), eq(Actor.HUMAN), eq(2), eq(null),
                eq(RunStatus.RUNNING), eq(null), eq(null), eq(null), payload.capture());
        assertEquals("reject", payload.getValue().get("decision"));
        assertEquals("按钮点错了", payload.getValue().get("note"));
        assertEquals(1, payload.getValue().get("rejectCount"));
        verifyNoInteractions(finisher);
        verify(sessionClient, times(1)).transferControl(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyInt());
    }

    @Test
    void confirmRejectBelowMaxCasFailureCompensatesM2WithoutNoteOrWake() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "RUNNING", 2, 3)).thenReturn(0);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4)).thenReturn(1);

        status409("session-state-conflict", () -> service.confirm("p1", "bearer", "r1",
                new ConfirmRequest("reject", "按钮点错了", 2)));

        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        InOrder order = inOrder(sessionClient, runRepo);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2);
        order.verify(runRepo).casConfirmReject("r1", "RUNNING", 2, 3);
        order.verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        order.verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4);
        verifyNoInteractions(writer, finisher);
        verify(registry, never()).setConfirmNote(anyString(), anyString());
        verify(registry, never()).wake(anyString());
    }

    @Test
    void confirmRejectBelowMaxEventFailureRollsBackCompensatesAndDoesNotFeedNote() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 0));
        AgentRunEntity fresh = run("RUNNING", "s1", 3, 1);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "RUNNING", 2, 3)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(fresh));
        doThrow(new IllegalStateException("confirm.resolved write failed")).when(writer)
                .append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), any(), any(), any(), any(), any(), any(), any(),
                        any());
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4)).thenReturn(1);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.confirm("p1", "bearer",
                "r1", new ConfirmRequest("reject", "按钮点错了", 2)));

        assertEquals("confirm.resolved write failed", ex.getMessage());
        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        verify(runRepo, times(1)).casConfirmReject("r1", "RUNNING", 2, 3);
        verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4);
        verify(registry, never()).setConfirmNote(anyString(), anyString());
        verify(registry, never()).wake(anyString());
        verifyNoInteractions(finisher);
    }

    @Test
    void confirmTerminalRejectCommitsCasEventAndFinisherInSingleTransaction() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 1));
        AgentRunEntity fresh = run("FAILED", "s1", 3, 2);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "FAILED", 2, 3)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(fresh));
        when(finisher.finishRejectedTwice("r1")).thenReturn(true);

        ConfirmResponse resp = service.confirm("p1", "bearer", "r1",
                new ConfirmRequest("reject", "还是不对", 2));

        assertEquals(RunStatus.FAILED, resp.status());
        assertEquals(2, resp.rejectCount());
        assertEquals(1, tx.begun);
        assertEquals(1, tx.commits);
        assertEquals(0, tx.rollbacks);
        assertEquals(List.of("tx:begin", "tx:commit"), tx.journal);
        InOrder order = inOrder(runRepo, writer, finisher);
        order.verify(runRepo).casConfirmReject("r1", "FAILED", 2, 3);
        order.verify(writer).append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), eq(Actor.HUMAN), eq(2), eq(null),
                eq(RunStatus.FAILED), eq(null), eq(null), eq(null), any());
        order.verify(finisher).finishRejectedTwice("r1");
        verify(sessionClient, times(1)).transferControl(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyInt());
        verify(registry, never()).wake(anyString());
        verify(registry, never()).setConfirmNote(anyString(), anyString());
    }

    @Test
    void confirmTerminalRejectRetriesWholeTransactionOnceAfterFinisherFailure() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 1));
        AgentRunEntity fresh = run("FAILED", "s1", 3, 2);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "FAILED", 2, 3)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(fresh));
        when(finisher.finishRejectedTwice("r1"))
                .thenThrow(new IllegalStateException("run.finished write failed"))
                .thenReturn(true);

        ConfirmResponse resp = service.confirm("p1", "bearer", "r1",
                new ConfirmRequest("reject", "还是不对", 2));

        assertEquals(RunStatus.FAILED, resp.status());
        assertEquals(2, resp.rejectCount());
        assertEquals(2, tx.begun);
        assertEquals(1, tx.commits);
        assertEquals(1, tx.rollbacks);
        assertEquals(List.of("tx:begin", "tx:rollback", "tx:begin", "tx:commit"), tx.journal);
        verify(runRepo, times(2)).casConfirmReject("r1", "FAILED", 2, 3);
        verify(writer, times(2)).append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), any(), any(), any(), any(),
                any(), any(), any(), any());
        verify(finisher, times(2)).finishRejectedTwice("r1");
        // 只调用过一次 M2 交接；事务重试成功，不需要把控制权补偿回 HUMAN。
        verify(sessionClient, times(1)).transferControl(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyInt());
        verify(registry, never()).wake(anyString());
    }

    @Test
    void confirmTerminalRejectPersistentFinisherFailureRollsBackTwiceThenCompensatesM2() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 1));
        AgentRunEntity fresh = run("FAILED", "s1", 3, 2);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "FAILED", 2, 3)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(fresh));
        when(finisher.finishRejectedTwice("r1")).thenThrow(new IllegalStateException("run.finished write failed"));
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4)).thenReturn(1);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.confirm("p1", "bearer",
                "r1", new ConfirmRequest("reject", "还是不对", 2)));

        assertEquals("run.finished write failed", ex.getMessage());
        assertEquals(2, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(2, tx.rollbacks);
        assertEquals(List.of("tx:begin", "tx:rollback", "tx:begin", "tx:rollback"), tx.journal);
        verify(runRepo, times(2)).casConfirmReject("r1", "FAILED", 2, 3);
        verify(finisher, times(2)).finishRejectedTwice("r1");
        verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4);
        verify(registry, never()).wake(anyString());
        verify(registry, never()).setConfirmNote(anyString(), anyString());
    }

    @Test
    void confirmTerminalRejectEventFailureNeverCallsFinisherAndCompensatesAfterBothAttempts() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 1));
        AgentRunEntity fresh = run("FAILED", "s1", 3, 2);
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "FAILED", 2, 3)).thenReturn(1);
        when(runRepo.findById("r1")).thenReturn(Optional.of(fresh));
        doThrow(new IllegalStateException("confirm.resolved write failed")).when(writer)
                .append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), any(), any(), any(), any(), any(), any(), any(),
                        any());
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4)).thenReturn(1);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.confirm("p1", "bearer",
                "r1", new ConfirmRequest("reject", "还是不对", 2)));

        assertEquals("confirm.resolved write failed", ex.getMessage());
        assertEquals(2, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(2, tx.rollbacks);
        verify(writer, times(2)).append(eq("r1"), eq(RunEventType.CONFIRM_RESOLVED), any(), any(), any(), any(),
                any(), any(), any(), any());
        verify(finisher, never()).finishRejectedTwice(anyString());
        verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4);
        verify(registry, never()).wake(anyString());
    }

    @Test
    void confirmTerminalRejectCasConflictDoesNotRetryAndCompensatesM2() {
        givenRun(run("WAITING_CONFIRM", "s1", 2, 1));
        when(credentials.get("r1")).thenReturn("tok");
        when(sessionClient.transferControl("s1", "p1", "tok", "AGENT", "agent_handover", 2))
                .thenReturn(new ControlInfo("AGENT", 3, 1L));
        when(runRepo.casConfirmReject("r1", "FAILED", 2, 3)).thenReturn(0);
        when(sessionClient.transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3))
                .thenReturn(new ControlInfo("HUMAN", 4, 1L));
        when(runRepo.casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4)).thenReturn(1);

        status409("session-state-conflict", () -> service.confirm("p1", "bearer", "r1",
                new ConfirmRequest("reject", "还是不对", 2)));

        assertEquals(1, tx.begun);
        assertEquals(0, tx.commits);
        assertEquals(1, tx.rollbacks);
        verify(runRepo, times(1)).casConfirmReject("r1", "FAILED", 2, 3);
        verifyNoInteractions(writer, finisher);
        verify(sessionClient).transferControl("s1", "p1", "tok", "HUMAN", "user_takeover", 3);
        verify(runRepo).casControl("r1", "WAITING_CONFIRM", "WAITING_CONFIRM", 2, 4);
        verify(registry, never()).wake(anyString());
        verify(registry, never()).setConfirmNote(anyString(), anyString());
    }
}
