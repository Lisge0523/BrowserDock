package com.minibrowser.server.m3.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.minibrowser.server.m3.client.ControlInfo;
import com.minibrowser.server.m3.client.SessionStatusInfo;
import com.minibrowser.server.m3.model.RunFailReason;
import com.minibrowser.server.m3.client.M3ClientException;
import com.minibrowser.server.m3.client.SessionClient;
import com.minibrowser.server.m3.config.M3Properties;
import com.minibrowser.server.m3.entity.AgentRunEntity;
import com.minibrowser.server.m3.event.EventPayloads;
import com.minibrowser.server.m3.event.RunEventWriter;
import com.minibrowser.server.m3.model.Actor;
import com.minibrowser.server.m3.model.RunEventType;
import com.minibrowser.server.m3.model.RunStatus;
import com.minibrowser.server.m3.repo.AgentRunRepository;
import com.minibrowser.server.m3.run.RunCredentials;
import com.minibrowser.server.m3.run.RunFinisher;
import com.minibrowser.server.m3.run.RunRegistry;
import com.minibrowser.server.m3.support.RunLocks;
import com.minibrowser.server.m3.web.M3ApiException;
import com.minibrowser.server.m3.web.dto.M3Dtos.ConfirmRequest;
import com.minibrowser.server.m3.web.dto.M3Dtos.ConfirmResponse;
import com.minibrowser.server.m3.web.dto.M3Dtos.RunStatusResponse;
import com.minibrowser.server.m3.web.dto.M3Dtos.StopRunRequest;
import com.minibrowser.server.m3.web.dto.M3Dtos.TakeoverResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;
import java.util.function.Supplier;

/**
 * M3 运行控制：stop / takeover / return / confirm。
 *
 * <p>语义见 docs/开发文档/03-接口契约实现清单.md §2.4–2.7 与 06-跨模块集成对接.md §3：
 * M2 控制权转移是唯一事实来源；每次成功转移后把 M2 返回的新版本写入 agent_run.control_version 镜像。
 * M2 失败不改本地状态（takeover 需回滚 WAITING_HUMAN→RUNNING），M2 报 409 统一映射为 HTTP 409
 * {@code session-version-conflict}（confirm 在 WAITING_CONFIRM 前置校验失败为 {@code session-state-conflict}）。
 * 例外：WAITING_CONFIRM 下 ask_human 已把 M2 控制锁转给 HUMAN（agent_handover）并镜像了新版本，
 * 确认门页的人工接管只需本地 CAS WAITING_CONFIRM→WAITING_HUMAN，不再调用 M2、controlVersion 保持不变。
 *
 * <p>并发与一致性约定（stop / takeover / return / confirm）：
 * <ul>
 *   <li>锁顺序固定为 {@code lockFor(runId) → registry.stateLock(runId) → RunEventWriter 的 per-run 锁}。
 *       stop / takeover / return / confirm 都先持有 lockFor 再调用 M2 或进入 stateLock；RunFinisher / RunExecutor
 *       只使用 stateLock（必要时在 stateLock 内再取 writer 锁），不存在“持有 stateLock 再等 lockFor”的反向路径。
 *       stop 也纳入 lockFor，因此同一进程内 stop 不会与 confirm/return/takeover 的 M2 调用交错；
 *       DeadlineScanner / RunExecutor 仍可只凭 stateLock 抢终态，所以本地 CAS 失败后的 M2 补偿依然必需。</li>
 *   <li>M2 网络调用不放进 stateLock 或本地数据库事务；本地 CAS 与关键事件（human.takeover / human.return /
 *       confirm.resolved / reject 终态的 run.finished）放在同一事务内提交，中途异常整体回滚，不留下
 *       “状态已变但事件缺失/终态未收口”的半状态。</li>
 *   <li>M2 已成功但本地提交失败（CAS 未命中、事件/终态写入异常）时，用 M2 返回的新版本 best-effort 补偿回
 *       原 holder（expectedVersion 防止覆盖并发推进）；补偿失败只告警并保留原本的 409/异常语义。</li>
 * </ul>
 *
 * <p>驳回终态的副作用时机：驳回终态事务内会调用 RunFinisher，但它的进程内/远程副作用（{@code registry.cancel}
 * 与 best-effort {@code stopSession}）已延迟到本地事务提交成功后的 afterCommit 回调执行（仍在 lockFor/stateLock
 * 内，且回调异常只告警不影响提交结果）。若事件/终态写入在提交前失败，数据库（CAS、confirm.resolved、
 * run.finished）整体回滚，且不会取消运行循环或停止 M2 会话：执行器句柄保持 active，外层补偿把 M2 控制权拨回
 * HUMAN 并对齐本地镜像版本后，后续可继续 reject/approve（approve 放行时可正常唤醒执行器）。整体重试一次仍失败时
 * 本地保持 WAITING_CONFIRM（镜像版本可能未对齐），仍可依赖用户再次发起 stop 收口为终态 STOPPED，不会出现
 * “已 FAILED 却无 run.finished”的半终态。
 */
@Service
public class ControlService {

    private static final Logger log = LoggerFactory.getLogger(ControlService.class);
    private static final long PARK_TIMEOUT_MS = 3000L;
    private static final Set<String> STOP_REASONS = Set.of("user", "system", "deadline");
    private static final int MAX_NOTE_LENGTH = 500;
    private static final String HOLDER_AGENT = "AGENT";
    private static final String HOLDER_HUMAN = "HUMAN";
    private static final String REASON_USER_TAKEOVER = "user_takeover";
    private static final String REASON_USER_RELEASE = "user_release";
    private static final String REASON_AGENT_HANDOVER = "agent_handover";
    /**
     * 驳回终态的本地事务最多尝试次数：终态事务内包含 RunFinisher（其取消运行循环、best-effort 停止 M2 会话的
     * 副作用延迟到提交成功后的 afterCommit 执行）；若提交失败，数据库事务整体回滚且不会触发这些副作用，
     * 回滚后立刻整体重试一次（每次尝试都是新事务），瞬时故障可直接收敛到一致终态，仍失败才放弃并补偿 M2。
     */
    private static final int TERMINAL_LOCAL_ATTEMPTS = 2;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AgentRunRepository runRepo;
    private final RunFinisher finisher;
    private final RunRegistry registry;
    private final SessionClient sessionClient;
    private final RunCredentials credentials;
    private final RunEventWriter writer;
    private final M3Properties properties;
    /** 固定数量的分段锁，避免同一运行中的控制操作交错。 */
    private final RunLocks locks = new RunLocks();
    /** 本地 CAS + 关键事件 + 终态收口的编程式事务模板；默认 REQUIRED，加入调用方已有事务（如有）。 */
    private final TransactionTemplate transactions;

    public ControlService(AgentRunRepository runRepo, RunFinisher finisher, RunRegistry registry,
                          SessionClient sessionClient, RunCredentials credentials, RunEventWriter writer,
                          M3Properties properties, PlatformTransactionManager transactionManager) {
        this.runRepo = runRepo;
        this.finisher = finisher;
        this.registry = registry;
        this.sessionClient = sessionClient;
        this.credentials = credentials;
        this.writer = writer;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------ stop

    /** POST /runs/{runId}/stop：先 CAS 终态再 best-effort 停会话；asyncPending=调用时当前步是否仍在执行。 */
    public RunStatusResponse stop(String projectId, String runId, StopRunRequest request) {
        // 与 takeover/return/confirm 共用 lockFor（锁顺序 lockFor → stateLock）：stop 等待在途的 M2 控制权转移完成，
        // 保证“M2 成功但本地提交失败”时不会被 stop 抢先改终态，补偿/回滚路径可确定地执行。
        // 等待期间不持 stateLock，循环的在途动作与留证仍可正常完成；DeadlineScanner / 循环自身的终态收口不受此锁约束。
        synchronized (lockFor(runId)) {
            AgentRunEntity run = requireRun(projectId, runId);
            String reason = request == null || request.reason() == null || request.reason().isBlank()
                    ? "user" : request.reason().trim().toLowerCase();
            if (!STOP_REASONS.contains(reason)) {
                throw M3ApiException.invalidArgument("reason 只能是 user / system / deadline");
            }
            if (RunStatus.valueOf(run.getStatus()).terminal()) {
                throw M3ApiException.conflict("session-state-conflict", "运行已处于终态，不能停止");
            }
            boolean asyncPending = registry.isBusy(runId);
            Actor actor = "user".equals(reason) ? Actor.HUMAN : Actor.SYSTEM;
            boolean ok = finisher.stopRun(runId, reason, actor);
            AgentRunEntity fresh = runRepo.findById(runId).orElse(run);
            if (!ok || !RunStatus.valueOf(fresh.getStatus()).terminal()) {
                throw M3ApiException.conflict("session-state-conflict", "运行状态已变化，不能停止");
            }
            return new RunStatusResponse(runId, RunStatus.valueOf(fresh.getStatus()), cv(fresh), asyncPending);
        }
    }

    // ------------------------------------------------------------------ takeover

    /**
     * 人工接管：RUNNING 先预约安全点，动作和截图完成后才允许转移控制权；
     * WAITING_CONFIRM 下控制锁已在 HUMAN，只需本地 CAS 迁移状态。
     */
    public TakeoverResponse takeover(String projectId, String bearer, String runId) {
        AgentRunEntity run = requireRun(projectId, runId);
        if (RunStatus.WAITING_CONFIRM.name().equals(run.getStatus())) {
            return takeoverFromConfirm(projectId, runId);
        }
        if (!RunStatus.RUNNING.name().equals(run.getStatus())) {
            throw M3ApiException.conflict("session-state-conflict", "只有 RUNNING 或 WAITING_CONFIRM 的运行可以接管");
        }
        String sessionId = run.getSessionId();
        if (sessionId == null || sessionId.isBlank()) {
            throw M3ApiException.conflict("session-state-conflict", "运行尚未建立浏览器会话，不能接管");
        }
        // 等待时不持有状态锁，允许在途动作完成留证，stop 仍能随时取消。
        if (!registry.reserveTakeover(runId, PARK_TIMEOUT_MS)) {
            throw M3ApiException.conflict("session-state-conflict", "Agent 未停在安全点，请刷新后重试");
        }
        try {
            synchronized (lockFor(runId)) {
                // 锁内重读，避免把等待安全点期间已变化的 stale 状态/版本写进去。
                AgentRunEntity fresh = requireRun(projectId, runId);
                if (!RunStatus.RUNNING.name().equals(fresh.getStatus())) {
                    throw M3ApiException.conflict("session-state-conflict", "运行状态已变化，请刷新后重试");
                }
                String freshSessionId = fresh.getSessionId();
                if (freshSessionId == null || freshSessionId.isBlank()) {
                    throw M3ApiException.conflict("session-state-conflict", "运行尚未建立浏览器会话，不能接管");
                }
                return transferToHuman(projectId, bearer, runId, freshSessionId, cv(fresh));
            }
        } finally {
            registry.releaseTakeover(runId);
        }
    }

    /**
     * 确认门直接接管：ask_human 已把 M2 控制锁转给 HUMAN（agent_handover）并镜像了新版本，
     * 这里只做本地 WAITING_CONFIRM→WAITING_HUMAN 迁移，不调用 M2 transferControl，controlVersion 不递增。
     * 锁顺序与 confirm/return 一致：lockFor → stateLock。
     */
    private TakeoverResponse takeoverFromConfirm(String projectId, String runId) {
        synchronized (lockFor(runId)) {
            AgentRunEntity run = requireRun(projectId, runId);
            if (!RunStatus.WAITING_CONFIRM.name().equals(run.getStatus())) {
                throw M3ApiException.conflict("session-state-conflict", "运行状态已变化，请刷新后重试");
            }
            String sessionId = run.getSessionId();
            if (sessionId == null || sessionId.isBlank()) {
                throw M3ApiException.conflict("session-state-conflict", "运行尚未建立浏览器会话，不能接管");
            }
            int mirror = cv(run);
            // 本地 CAS 与 human.takeover 事件同一事务提交：事件写入失败会连同状态迁移一起回滚，
            // 不会出现“WAITING_HUMAN 已落库但 takeover 事件缺失/返回 500”的半状态。
            inLocalTransaction(runId, () -> {
                if (runRepo.casControl(runId, RunStatus.WAITING_CONFIRM.name(), RunStatus.WAITING_HUMAN.name(),
                        mirror, mirror) == 0) {
                    throw M3ApiException.conflict("session-state-conflict", "运行状态已变化，请刷新后重试");
                }
                writer.append(runId, RunEventType.HUMAN_TAKEOVER, Actor.HUMAN, null, null, RunStatus.WAITING_HUMAN,
                        null, null, null, EventPayloads.payload("holder", HOLDER_HUMAN, "controlVersion", mirror));
            });
            return new TakeoverResponse(runId, RunStatus.WAITING_HUMAN, mirror, sessionId,
                    "/ws/sessions/" + sessionId + "/frames");
        }
    }

    private TakeoverResponse transferToHuman(String projectId, String bearer, String runId, String sessionId, int mirror) {
        if (runRepo.casControl(runId, RunStatus.RUNNING.name(), RunStatus.WAITING_HUMAN.name(), mirror, mirror) == 0) {
            throw M3ApiException.conflict("session-state-conflict", "运行状态已变化，请刷新后重试");
        }
        ControlInfo info;
        try {
            info = sessionClient.transferControl(sessionId, projectId, credential(runId, bearer),
                    HOLDER_HUMAN, REASON_USER_TAKEOVER, mirror);
        } catch (M3ClientException ex) {
            rollbackToRunning(runId, mirror);
            if (ex.status() == 409) {
                throw M3ApiException.conflict("session-version-conflict", "会话控制权版本已变化，请刷新后重试");
            }
            log.warn("m3 takeover transferControl failed runId={} sessionId={}: {}", runId, sessionId, ex.toString());
            throw new M3ApiException(500, "internal", "会话控制权转移失败");
        } catch (RuntimeException ex) {
            rollbackToRunning(runId, mirror);
            log.warn("m3 takeover transferControl error runId={} sessionId={}: {}", runId, sessionId, ex.toString());
            throw new M3ApiException(500, "internal", "会话控制权转移失败");
        }
        int newVer = info == null || info.version() == null ? mirror : info.version();
        try {
            // 镜像 M2 新版本 + 写 human.takeover 原子提交；失败则连同 CAS 一起回滚。
            inLocalTransaction(runId, () -> {
                if (runRepo.casControl(runId, RunStatus.WAITING_HUMAN.name(), RunStatus.WAITING_HUMAN.name(),
                        mirror, newVer) == 0) {
                    log.warn("m3 takeover CAS failed after M2 success runId={} mirror={} newVer={}", runId, mirror, newVer);
                    throw M3ApiException.conflict("session-state-conflict", "接管期间运行状态已变化，请刷新后重试");
                }
                writer.append(runId, RunEventType.HUMAN_TAKEOVER, Actor.HUMAN, null, null, RunStatus.WAITING_HUMAN,
                        null, null, null, EventPayloads.payload("holder", HOLDER_HUMAN, "controlVersion", newVer));
            });
        } catch (RuntimeException ex) {
            // M2 已经切到 HUMAN/newVer 而本地提交失败：尽力把 M2 拨回 AGENT，并把仍停在 WAITING_HUMAN/mirror 的
            // 本地行恢复为 RUNNING（已被 stop/终态推进的行不会被改回），然后保留原始 409/异常语义抛出。
            recoverFailedTakeover(projectId, bearer, runId, sessionId, mirror, newVer, info);
            throw ex;
        }
        return new TakeoverResponse(runId, RunStatus.WAITING_HUMAN, newVer, sessionId,
                "/ws/sessions/" + sessionId + "/frames");
    }

    // ------------------------------------------------------------------ return

    /** POST /runs/{runId}/return：WAITING_HUMAN→ M2 AGENT → RUNNING → 写 human.return → 唤醒循环。 */
    public RunStatusResponse returnControl(String projectId, String bearer, String runId) {
        synchronized (lockFor(runId)) {
            AgentRunEntity run = requireRun(projectId, runId);
            if (!RunStatus.WAITING_HUMAN.name().equals(run.getStatus())) {
                throw M3ApiException.conflict("session-state-conflict", "只有人工接管中的运行可以交还");
            }
            String sessionId = run.getSessionId();
            if (sessionId == null || sessionId.isBlank()) {
                throw M3ApiException.conflict("session-state-conflict", "运行尚未建立浏览器会话，不能交还");
            }
            int mirror = cv(run);
            ControlInfo info = releaseForDecision(projectId, bearer, run, REASON_USER_RELEASE);
            int newVer = info == null || info.version() == null ? mirror : info.version();
            try {
                // 本地 WAITING_HUMAN→RUNNING + 镜像版本 + human.return 同一事务提交；失败整体回滚。
                inLocalTransaction(runId, () -> {
                    if (runRepo.casControl(runId, RunStatus.WAITING_HUMAN.name(), RunStatus.RUNNING.name(), mirror, newVer) == 0) {
                        log.warn("m3 return CAS failed after M2 success runId={} mirror={} newVer={}", runId, mirror, newVer);
                        throw M3ApiException.conflict("session-state-conflict", "运行状态已变化，请刷新后重试");
                    }
                    writer.append(runId, RunEventType.HUMAN_RETURN, Actor.HUMAN, null, null, RunStatus.RUNNING,
                            null, null, null, EventPayloads.payload("holder", HOLDER_AGENT, "controlVersion", newVer));
                });
            } catch (RuntimeException ex) {
                // M2 已回到 AGENT/newVer 而本地提交失败：尽力拨回 HUMAN/user_takeover，成功后把本地镜像版本对齐；
                // 补偿异常只告警，保留原 409/异常语义；不唤醒循环。
                revertToHumanAfterLocalFailure(projectId, bearer, runId, sessionId,
                        RunStatus.WAITING_HUMAN.name(), mirror, newVer, info);
                throw ex;
            }
            registry.wake(runId);
            return new RunStatusResponse(runId, RunStatus.RUNNING, newVer, false);
        }
    }

    // ------------------------------------------------------------------ confirm

    /** POST /runs/{runId}/confirm：approve 放行；reject 计数并回灌 note；达到 maxRejects 终态 FAILED/REJECTED_TWICE。 */
    public ConfirmResponse confirm(String projectId, String bearer, String runId, ConfirmRequest request) {
        String decision = request == null || request.decision() == null ? "" : request.decision().trim().toLowerCase();
        if (!"approve".equals(decision) && !"reject".equals(decision)) {
            throw M3ApiException.invalidArgument("decision 只能是 approve / reject");
        }
        Integer requestVersion = request == null ? null : request.controlVersion();
        if (requestVersion == null) {
            throw M3ApiException.invalidArgument("controlVersion 必填");
        }
        String note = request.note() == null ? null : request.note().trim();
        if ("reject".equals(decision)) {
            if (note == null || note.isEmpty()) {
                throw M3ApiException.invalidArgument("reject 必须填写 note 说明原因");
            }
            if (note.length() > MAX_NOTE_LENGTH) {
                throw M3ApiException.invalidArgument("note 长度不能超过 500 字符");
            }
        } else if (note != null && note.length() > MAX_NOTE_LENGTH) {
            note = note.substring(0, MAX_NOTE_LENGTH);
        }
        synchronized (lockFor(runId)) {
            AgentRunEntity run = requireRun(projectId, runId);
            if (!RunStatus.WAITING_CONFIRM.name().equals(run.getStatus())) {
                throw M3ApiException.conflict("session-state-conflict", "只有等待确认的运行可以确认");
            }
            int mirror = cv(run);
            if (requestVersion != mirror) {
                throw M3ApiException.conflict("session-version-conflict", "controlVersion 已过期，请刷新后重试");
            }
            String sessionId = run.getSessionId();
            if (sessionId == null || sessionId.isBlank()) {
                throw M3ApiException.conflict("session-state-conflict", "运行尚未建立浏览器会话，不能确认");
            }
            Integer expected = request.expectedConfirmSeq();
            if (expected == null) {
                if (properties.isRequireConfirmSeq()) {
                    throw M3ApiException.conflict("session-state-conflict", "缺少确认序号，请刷新后重新核对");
                }
                log.warn("m3 confirm legacy request without expectedConfirmSeq");
                expected = runRepo.pendingConfirmSeq(runId);
                if (expected == null) {
                    throw M3ApiException.conflict("session-state-conflict", "无法匹配唯一的待确认请求，请刷新核对");
                }
            } else {
                checkPending(runId, expected);
            }
            if ("approve".equals(decision)) checkApprovalAllowed(runId, expected);
            // 确认门期间锁在 HUMAN 手里，先把控制权交回 AGENT 再推进本地状态
            ControlInfo info = releaseForDecision(projectId, bearer, run, REASON_AGENT_HANDOVER);
            int newVer = info == null || info.version() == null ? mirror : info.version();
            try {
                return applyConfirmLocally(runId, run, decision, note, mirror, newVer, expected);
            } catch (RuntimeException ex) {
                // M2 已回到 AGENT/newVer 而本地提交失败：尽力拨回 HUMAN/user_takeover 并对齐本地镜像版本；
                // 补偿异常只告警，保留原 409/异常语义；不唤醒循环、不写 confirm 备注。
                revertToHumanAfterLocalFailure(projectId, bearer, runId, sessionId,
                        RunStatus.WAITING_CONFIRM.name(), mirror, newVer, info);
                throw ex;
            }
        }
    }

    // 只有用户显式归还或已校验过的批准、驳回才会进入这里。断线、轮询均不能替用户做决定。
    private ControlInfo releaseForDecision(String projectId, String bearer, AgentRunEntity run, String reason) {
        String id = run.getId();
        String sessionId = run.getSessionId();
        String token = credential(id, bearer);
        int mirror = cv(run);
        try {
            return sessionClient.transferControl(sessionId, projectId, token, HOLDER_AGENT, reason, mirror);
        } catch (M3ClientException ex) {
            if (missingSession(ex)) throw closeLostSession(id, RunFailReason.SESSION_EXPIRED);
            if (ex.status() != 409) {
                log.warn("m3 control failed runId={} status={} code={}", id, ex.status(), ex.code());
                throw new M3ApiException(500, "internal", "会话控制权转移失败");
            }
            boolean stale = "session-version-conflict".equals(ex.code());
            SessionStatusInfo snapshot = null;
            try {
                snapshot = sessionClient.getSession(sessionId, projectId, token);
            } catch (RuntimeException lookup) {
                if (lookup instanceof M3ClientException client && missingSession(client)) {
                    throw closeLostSession(id, RunFailReason.SESSION_EXPIRED);
                }
                log.warn("m3 control lookup failed runId={} type={}", id, lookup.getClass().getSimpleName());
            }
            if (snapshot != null) {
                String status = snapshot.status();
                if ("STOPPED".equals(status) || "STOPPING".equals(status) || "DESTROYED".equals(status)) {
                    throw closeLostSession(id, RunFailReason.SESSION_EXPIRED);
                }
                if ("FAILED".equals(status)) throw closeLostSession(id, RunFailReason.SESSION_LOST);
                ControlInfo current = snapshot.control();
                if (stale && "READY".equals(status) && current != null && current.version() != null) {
                    // 只接受一次自动交还。多次变更需要重新核对，不猜测中间发生过什么。
                    if (HOLDER_AGENT.equals(current.holder()) && current.version().longValue() - mirror == 1) {
                        return current;
                    }
                    alignHumanMirror(projectId, id, sessionId, run.getStatus(), mirror, current);
                }
            }
            if (stale) throw M3ApiException.conflict("session-version-conflict", "会话控制权已变化，请刷新后重试");
            throw M3ApiException.conflict("session-state-conflict", "浏览器会话暂不可用，请刷新查看运行状态");
        } catch (RuntimeException ex) {
            log.warn("m3 control error runId={} type={}", id, ex.getClass().getSimpleName());
            throw new M3ApiException(500, "internal", "会话控制权转移失败");
        }
    }

    private static boolean missingSession(M3ClientException error) {
        return error.status() == 404 && "session-not-found".equals(error.code());
    }

    private M3ApiException closeLostSession(String runId, RunFailReason reason) {
        String message = reason == RunFailReason.SESSION_EXPIRED ? "浏览器会话已过期" : "浏览器会话已中断";
        finisher.finishFailed(runId, reason, message);
        return M3ApiException.conflict("session-state-conflict", message + "，请重新发起任务");
    }

    private void checkApprovalAllowed(String runId, int seq) {
        String payload = runRepo.confirmPayload(runId, seq).orElseThrow(() ->
                M3ApiException.conflict("session-state-conflict", "确认请求已变化，请刷新核对"));
        try {
            var request = JSON.readTree(payload);
            if (request != null && request.isObject()
                    && !request.has("truncated") && !request.has("serializeError") && !request.has("raw")
                    && (!request.has("manualOnly") || BooleanNode.FALSE.equals(request.get("manualOnly")))
                    && (!request.hasNonNull("blockingDialog") || BooleanNode.FALSE.equals(request.get("blockingDialog")))) {
                return;
            }
        } catch (JsonProcessingException ignored) {
            // 请求载荷不可读时需由人接管，不能默认放行。
        }
        throw M3ApiException.conflict("session-state-conflict", "此操作需要人工处理，请接管浏览器");
    }

    private void checkPending(String runId, int seq) {
        if (seq < 1 || !Integer.valueOf(seq).equals(runRepo.pendingConfirmSeq(runId))) {
            throw M3ApiException.conflict("session-state-conflict", "确认内容已更新，请重新核对");
        }
    }

    /** 先获取与开启确认门的 CAS 相同的行锁，再读取事件，直到 CAS 与 resolved 一起提交。 */
    private void lockAndCheckPending(String runId, int seq) {
        runRepo.findForUpdate(runId).orElseThrow(() ->
                M3ApiException.conflict("session-state-conflict", "运行已变化，请刷新"));
        checkPending(runId, seq);
    }

    // ------------------------------------------------------------------ local transaction & M2 compensation

    /**
     * confirm 的本地提交：approve / 未达上限的 reject 是“CAS + confirm.resolved 事件”单事务；
     * 达到上限的 reject 把 CAS（reject_count+1、FAILED、镜像新版本）、confirm.resolved 与
     * {@link RunFinisher#finishRejectedTwice(String)}（run.finished、failure_seq、终态收口）放在同一事务，
     * 全部提交或全部回滚。finisher 内的 repository 调用默认 REQUIRED，会加入本事务；它对 stateLock 的重入
     * 是同一把可重入监视器，不会自锁死；它不自行开启 TransactionTemplate，因此不会出现双重事务。
     *
     * <p>终态路径若事务失败：RunFinisher 的 registry.cancel / stopSession 已注册为 afterCommit 回调，回滚时
     * 不会执行（执行器句柄保持 active、M2 会话不被停止），整体重试一次（每次尝试都是新事务）；仍失败则异常上抛，
     * 由外层补偿 M2 控制权并保留原错误语义，后续仍可正常 approve/stop。
     */
    private ConfirmResponse applyConfirmLocally(String runId, AgentRunEntity run, String decision, String note,
                                                int mirror, int newVer, int expected) {
        if ("approve".equals(decision)) {
            inLocalTransaction(runId, () -> {
                lockAndCheckPending(runId, expected);
                checkApprovalAllowed(runId, expected);
                if (runRepo.casControl(runId, RunStatus.WAITING_CONFIRM.name(), RunStatus.RUNNING.name(), mirror, newVer) == 0) {
                    log.warn("m3 confirm approve CAS failed after M2 success runId={} mirror={}", runId, mirror);
                    throw M3ApiException.conflict("session-state-conflict", "运行状态已变化，请刷新后重试");
                }
                writer.append(runId, RunEventType.CONFIRM_RESOLVED, Actor.HUMAN, run.getStepsUsed(), null, RunStatus.RUNNING,
                        null, null, null, EventPayloads.confirmResolved("approve", note, nz(run.getRejectCount())));
            });
            registry.recordApproval(runId, expected, newVer);
            registry.wake(runId);
            return new ConfirmResponse(runId, RunStatus.RUNNING, nz(run.getRejectCount()));
        }

        int maxRejects = maxRejects();
        int nextCount = nz(run.getRejectCount()) + 1;
        boolean terminal = nextCount >= maxRejects;
        String toStatus = terminal ? RunStatus.FAILED.name() : RunStatus.RUNNING.name();
        int attempts = terminal ? TERMINAL_LOCAL_ATTEMPTS : 1;
        for (int attempt = 1; ; attempt++) {
            try {
                AgentRunEntity fresh = inLocalTransaction(runId, () -> {
                    lockAndCheckPending(runId, expected);
                    if (runRepo.casConfirmReject(runId, toStatus, mirror, newVer) == 0) {
                        log.warn("m3 confirm reject CAS failed after M2 success runId={} mirror={}", runId, mirror);
                        throw M3ApiException.conflict("session-state-conflict", "运行状态已变化，请刷新后重试");
                    }
                    AgentRunEntity latest = runRepo.findById(runId).orElse(run);
                    int rejectCount = nz(latest.getRejectCount());
                    writer.append(runId, RunEventType.CONFIRM_RESOLVED, Actor.HUMAN, latest.getStepsUsed(), null,
                            terminal ? RunStatus.FAILED : RunStatus.RUNNING, null, null, null,
                            EventPayloads.confirmResolved("reject", note, rejectCount));
                    if (terminal) {
                        finisher.finishRejectedTwice(runId);
                    }
                    return latest;
                });
                int rejectCount = nz(fresh.getRejectCount());
                if (terminal) {
                    AgentRunEntity after = runRepo.findById(runId).orElse(fresh);
                    return new ConfirmResponse(runId, RunStatus.valueOf(after.getStatus()), rejectCount);
                }
                // 未达上限：事务提交后再把驳回说明注入下一轮 prompt，然后唤醒循环继续观察
                registry.setConfirmNote(runId, note);
                registry.wake(runId);
                return new ConfirmResponse(runId, RunStatus.RUNNING, rejectCount);
            } catch (RuntimeException ex) {
                // CAS 未命中是确定性冲突，重试没有意义；其它异常（事件/终态写入失败）对应事务已整体回滚。
                boolean deterministicConflict = ex instanceof M3ApiException api && api.getStatus() == 409;
                if (deterministicConflict || attempt >= attempts) {
                    throw ex;
                }
                log.warn("m3 confirm terminal reject local transaction failed runId={} attempt={}/{} -> retry: {}",
                        runId, attempt, attempts, ex.toString());
            }
        }
    }

    private int maxRejects() {
        return properties == null ? 2 : Math.max(1, properties.getMaxRejects());
    }

    /**
     * 在 {@code registry.stateLock(runId)} 内执行一个本地数据库事务（锁定范围覆盖 begin/commit）：
     * 任何 RuntimeException/Error 都会触发整体回滚并原样抛出，不会留下只写了一半的 CAS/事件/终态。
     * 锁顺序：调用方已持有 lockFor → stateLock →（事务内的）RunEventWriter per-run 锁，与 RunFinisher 一致。
     */
    private <T> T inLocalTransaction(String runId, Supplier<T> work) {
        synchronized (registry.stateLock(runId)) {
            return transactions.execute(status -> work.get());
        }
    }

    private void inLocalTransaction(String runId, Runnable work) {
        inLocalTransaction(runId, () -> {
            work.run();
            return null;
        });
    }

    /**
     * M2 控制权是否真的被本次调用推动过。M2 的 transferControl 对“已经处于目标 holder”的请求是 no-op
     * （不递增版本、也不校验 expectedVersion）；只有返回版本与本地 mirror 不同，才说明发生了实际转移、
     * 本地失败后需要补偿回原 holder。版本为 null（异常响应）按未推动处理，不冒险反向转移。
     */
    private static boolean controlMoved(int mirror, ControlInfo info) {
        return info != null && info.version() != null && info.version() != mirror;
    }

    /**
     * M2 已成功但本地提交失败后的 best-effort 补偿：按 M2 返回的新版本 expectedVersion 把控制权拨回原 holder。
     * 任何异常（409 版本已变、404 会话已停、网络错误）只告警并返回 null：本地事务已经回滚/未提交，
     * 调用方仍抛出原本的 409/异常语义。expectedVersion 保证补偿不会覆盖期间发生的合法控制权转移。
     */
    private ControlInfo compensateControl(String runId, String projectId, String bearer, String sessionId,
                                          String holder, String reason, int expectedVersion) {
        try {
            return sessionClient.transferControl(sessionId, projectId, credential(runId, bearer),
                    holder, reason, expectedVersion);
        } catch (RuntimeException ex) {
            log.warn("m3 control compensation failed runId={} sessionId={} holder={} expectedVersion={}: {}",
                    runId, sessionId, holder, expectedVersion, ex.toString());
            return null;
        }
    }

    /**
     * returnControl / confirm 在 M2 已把控制权从 HUMAN 转给 AGENT、但本地事务提交失败后的补偿：
     * <ol>
     *   <li>M2 补偿：AGENT → HUMAN（reason=user_takeover，expectedVersion=M2 刚返回的 newVer）。</li>
     *   <li>补偿成功后，本地状态保持原样（WAITING_HUMAN / WAITING_CONFIRM），只把 control_version 镜像从
     *       mirror 对齐到补偿后的 M2 版本（casControl 同状态迁移）；若本地已被 stop/终态推进则 CAS 自然落空，
     *       不会改写别人的状态。对齐后本地与 M2 的 holder/version 再次一致，调用方重试即可正常推进。</li>
     *   <li>M2 未实际转移（no-op）或补偿失败：只记录告警/跳过，保留调用方原本的 409/异常语义。</li>
     * </ol>
     */
    private void revertToHumanAfterLocalFailure(String projectId, String bearer, String runId, String sessionId,
                                                String expectedLocalStatus, int mirror, int newVer, ControlInfo info) {
        if (!controlMoved(mirror, info)) {
            return;
        }
        ControlInfo restored = compensateControl(runId, projectId, bearer, sessionId,
                HOLDER_HUMAN, REASON_USER_TAKEOVER, newVer);
        if (restored == null || restored.version() == null) {
            return;
        }
        int restoredVersion = restored.version();
        try {
            synchronized (registry.stateLock(runId)) {
                int aligned = runRepo.casControl(runId, expectedLocalStatus, expectedLocalStatus, mirror, restoredVersion);
                if (aligned == 0) {
                    log.warn("m3 control mirror realign skipped runId={} status={} mirror={} restoredVersion={}",
                            runId, expectedLocalStatus, mirror, restoredVersion);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("m3 control mirror realign failed runId={} status={}: {}", runId, expectedLocalStatus, ex.toString());
            refreshHumanMirror(projectId, bearer, runId, sessionId, expectedLocalStatus, mirror);
        }
    }

    /** 补偿写回失败或 M2 拒绝旧版本时，读取权威快照。只更新镜像，不自动重放用户决定。 */
    private void alignHumanMirror(String projectId, String runId, String sessionId,
                                  String expectedStatus, int mirror, ControlInfo current) {
        if (current == null || !HOLDER_HUMAN.equals(current.holder())
                || current.version() == null || current.version() <= mirror) return;
        synchronized (registry.stateLock(runId)) {
            runRepo.alignWaitingControl(runId, projectId, sessionId, expectedStatus, mirror, current.version());
        }
    }

    private void refreshHumanMirror(String projectId, String bearer, String runId, String sessionId,
                                    String expectedStatus, int mirror) {
        try {
            var session = sessionClient.getSession(sessionId, projectId, credential(runId, bearer));
            if (session == null || !"READY".equals(session.status())) return;
            alignHumanMirror(projectId, runId, sessionId, expectedStatus, mirror, session.control());
        } catch (RuntimeException ex) {
            log.warn("m3 control refresh failed runId={} status={} error={}",
                    runId, expectedStatus, ex.getClass().getSimpleName());
        }
    }

    /**
     * takeover（RUNNING→WAITING_HUMAN）在 M2 已切成 HUMAN/newVer、但最终本地 CAS/事件事务失败后的恢复：
     * <ul>
     *   <li>M2 补偿：HUMAN → AGENT（reason=user_release，expectedVersion=newVer）。</li>
     *   <li>补偿成功：把仍停在 WAITING_HUMAN/mirror 的本地行放回 RUNNING 并镜像补偿后的版本，唤醒循环
     *       （本地事务回滚或 CAS 未命中都可恢复到接管前状态）。</li>
     *   <li>补偿失败：M2 仍停在本次成功转移后的 HUMAN/newVer，本地保持 WAITING_HUMAN，仅把镜像版本从
     *       mirror 对齐到 newVer（同状态 CAS），让后续 return/stop 仍可基于正确版本推进。</li>
     *   <li>两种 CAS 都以 status=WAITING_HUMAN 且 control_version=mirror 为条件：已被 stop/finisher 改为
     *       STOPPED/FAILED/SUCCEEDED 的行不会被改回；恢复过程中的异常只告警，调用方保留原本的 409/异常语义。</li>
     * </ul>
     */
    private void recoverFailedTakeover(String projectId, String bearer, String runId, String sessionId,
                                       int mirror, int newVer, ControlInfo info) {
        boolean moved = controlMoved(mirror, info);
        ControlInfo restored = moved
                ? compensateControl(runId, projectId, bearer, sessionId, HOLDER_AGENT, REASON_USER_RELEASE, newVer)
                : null;
        boolean compensated = restored != null;
        synchronized (registry.stateLock(runId)) {
            int updated;
            try {
                if (!moved || compensated) {
                    // 补偿成功（或 M2 本来就没动）：恢复为接管前的 RUNNING，并镜像 M2 当前版本。
                    int targetVersion = compensated && restored.version() != null ? restored.version() : mirror;
                    updated = runRepo.casControl(runId, RunStatus.WAITING_HUMAN.name(), RunStatus.RUNNING.name(),
                            mirror, targetVersion);
                } else {
                    // 补偿失败：M2 仍在 HUMAN/newVer；本地保持 WAITING_HUMAN，仅对齐镜像版本。
                    updated = runRepo.casControl(runId, RunStatus.WAITING_HUMAN.name(), RunStatus.WAITING_HUMAN.name(),
                            mirror, newVer);
                }
            } catch (RuntimeException ex) {
                log.warn("m3 takeover recovery failed runId={} mirror={} newVer={}: {}", runId, mirror, newVer, ex.toString());
                updated = 0;
            }
            if (updated == 0) {
                log.warn("m3 takeover recovery skipped runId={} mirror={} newVer={} moved={} compensated={}",
                        runId, mirror, newVer, moved, compensated);
            }
            if (updated > 0 && (!moved || compensated)) {
                // 只有本地确实恢复到 RUNNING 时才唤醒；补偿失败（M2 仍为 HUMAN）或已被 stop 抢走时不唤醒。
                registry.wake(runId);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private AgentRunEntity requireRun(String projectId, String runId) {
        if (runId == null || runId.isBlank()) {
            throw M3ApiException.notFound("run-not-found", "运行不存在");
        }
        return runRepo.findByIdAndProjectId(runId, projectId)
                .orElseThrow(() -> M3ApiException.notFound("run-not-found", "运行不存在或不属于当前项目"));
    }

    private String credential(String runId, String bearer) {
        String token = credentials == null ? null : credentials.get(runId);
        return token != null && !token.isBlank() ? token : bearer;
    }

    private void rollbackToRunning(String runId, int mirror) {
        try {
            int updated = runRepo.casControl(runId, RunStatus.WAITING_HUMAN.name(), RunStatus.RUNNING.name(), mirror, mirror);
            if (updated == 0) {
                log.warn("m3 takeover rollback skipped runId={} mirror={}", runId, mirror);
            }
        } catch (Exception ex) {
            log.warn("m3 takeover rollback failed runId={}: {}", runId, ex.toString());
        }
        registry.wake(runId);
    }

    private Object lockFor(String runId) {
        return locks.forRun(runId);
    }

    private static int cv(AgentRunEntity run) {
        return run.getControlVersion() == null ? 0 : run.getControlVersion();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
