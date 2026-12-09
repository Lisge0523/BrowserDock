package com.minibrowser.server.m2.service;

import com.minibrowser.server.m2.domain.BrowserSessionEntity;
import com.minibrowser.server.m2.domain.BrowserSessionRepository;
import com.minibrowser.server.m2.api.ApiException;
import com.minibrowser.server.m2.api.SessionDtos;
import com.minibrowser.server.m2.worker.WorkerGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * C2 会话状态机。整个 M2 的规则都收在这里，Controller 不许自己判断状态。
 *
 * <p>状态机（一期）：
 * <pre>
 *   CREATING --(worker 起来了)--> READY --(收到 stop / 空闲到期)--> STOPPING --> STOPPED
 *       \--(worker 起不来)--> FAILED
 * </pre>
 * 两条边界要记住：
 * <ul>
 *   <li>**没有 SKIPPED、没有 WAITING_HUMAN**。控制方在 control 字段里，不是状态。
 *       把"人正在操作"写成状态，会让状态机变成 5×2 的笛卡尔积，每个接口都要判断两组条件。</li>
 *   <li>**STOPPED / FAILED 是终态**，不可逆。重启一个会话等于重建一个会话，
 *       不是把状态改回去——那会把 worker 上并不存在的浏览器说成活着。</li>
 * </ul>
 */
@Service
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);

    /** 占着 worker 的状态。容量判断只看这几个，终态不占资源。 */
    private static final List<String> OCCUPYING = List.of("CREATING", "READY", "STOPPING");

    private final BrowserSessionRepository repo;
    private final WorkerGateway worker;
    private final int maxSessions;

    public SessionService(BrowserSessionRepository repo,
                          WorkerGateway worker,
                          @Value("${app.m2.max-sessions:4}") int maxSessions) {
        this.repo = repo;
        this.worker = worker;
        this.maxSessions = maxSessions;
    }

    @Transactional
    public SessionDtos.SessionResponse create(String projectId, SessionDtos.CreateRequest req) {
        validate(req);
        checkCapacity();

        Instant now = Instant.now();
        BrowserSessionEntity e = newEntity(projectId, req, now);
        repo.save(e);

        // 起浏览器是唯一会失败的外部调用，且慢。放在保存之后、标 READY 之前：
        // 失败时会话已经有一条 FAILED 记录，能查到"什么时候、哪一步挂的"。
        // 反过来先起浏览器再落库，进程起来了但库没写进去，那个浏览器就没人能回收。
        try {
            WorkerGateway.WorkerHandle handle = worker.start(
                    e.getId(), e.getViewportWidth(), e.getViewportHeight());
            e.setWorkerId(handle.workerId());
            e.setStatus("READY");
            e.setReadyAt(Instant.now());
            e.setIdleSince(Instant.now());
            e.setLastActiveAt(Instant.now());
            repo.save(e);
            return SessionDtos.SessionResponse.from(e);
        } catch (WorkerGateway.WorkerUnavailableException ex) {
            log.error("M2 会话 {} 启动失败", e.getId(), ex);
            e.setStatus("FAILED");
            e.setFailCode("WORKER_LOST");
            e.setFailMessage(truncate("浏览器 worker 未能启动会话：" + ex.getMessage(), 512));
            e.setStoppedAt(Instant.now());
            repo.save(e);
            throw new ApiException(503, "worker-unavailable",
                    "浏览器 worker 不可用，会话未创建成功。可稍后重建会话");
        }
    }

    @Transactional(readOnly = true)
    public SessionDtos.SessionResponse get(String projectId, String sessionId) {
        return SessionDtos.SessionResponse.from(load(projectId, sessionId));
    }

    @Transactional(readOnly = true)
    public SessionDtos.SessionList list(String projectId, String status, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        PageRequest pr = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<BrowserSessionEntity> result = (status == null || status.isBlank())
                ? repo.findByProjectId(projectId, pr)
                : repo.findByProjectIdAndStatus(projectId, status, pr);
        Instant now = Instant.now();
        List<SessionDtos.SessionListItem> items = result.getContent().stream()
                .map(e -> SessionDtos.SessionListItem.from(e, now))
                .toList();
        return new SessionDtos.SessionList(items, safePage, safeSize, result.getTotalElements());
    }

    /**
     * 停止会话。契约明确要求幂等：重复调用返 202，已 STOPPED 也不报错。
     * 所以这里**不做状态冲突检查**——那是对 {@code /act} 的要求，不是对 stop 的。
     */
    @Transactional
    public void stop(String projectId, String sessionId) {
        BrowserSessionEntity e = load(projectId, sessionId);
        String status = e.getStatus();
        if ("STOPPED".equals(status) || "FAILED".equals(status)) {
            return;
        }
        e.setStatus("STOPPING");
        e.setStopReason("api");
        repo.save(e);

        // 同步关浏览器：一期只有一个 worker、会话量小，异步化带来的"STOPPING 卡住"
        // 比省下的那几百毫秒更麻烦。等 Week2 上多 worker 再说。
        worker.stop(sessionId);

        e.setStatus("STOPPED");
        e.setStoppedAt(Instant.now());
        repo.save(e);
    }

    /**
     * 取会话，并把"不存在"和"不是你的"分开。
     *
     * <p>这里刻意**不**用 {@code findByIdAndProjectId} 一条 SQL 查完。那条路更"安全"
     * （压根查不出来），但它会让越权返回 404，而契约写的是 403 {@code project-mismatch}。
     * 调用方拿 403 知道"别重试，这是权限问题"，拿 404 会去重建会话——重建出来的
     * 还是别人的，白折腾一轮。契约是承诺，不是建议。
     *
     * <p>代价是会泄漏"这个 id 存在"这一比特。会话 id 是 UUID，猜到没有意义；
     * 而错误码用错会让前端写出错误的恢复逻辑，那个代价更大。
     */
    private BrowserSessionEntity load(String projectId, String sessionId) {
        BrowserSessionEntity e = repo.findById(sessionId)
                .orElseThrow(() -> new ApiException(404, "session-not-found",
                        "会话不存在或已被回收。请重新创建会话"));
        if (!projectId.equals(e.getProjectId())) {
            throw new ApiException(403, "project-mismatch",
                    "该会话不属于项目 " + projectId + "。这是越权，不要重试");
        }
        return e;
    }

    private void checkCapacity() {
        long occupying = repo.countByStatusIn(OCCUPYING);
        if (occupying >= maxSessions) {
            // 429 而不是 503：这是"资源满了，等一等再来"，不是"服务坏了"。
            // 两者的客户端动作不同——前者退避重试有意义，后者重试只会更糟。
            throw new ApiException(429, "worker-capacity-exhausted",
                    "当前占用的浏览器已达上限 " + maxSessions + " 个，请退避后重试");
        }
    }

    private void validate(SessionDtos.CreateRequest req) {
        if (req == null) {
            throw new ApiException(400, "invalid-argument", "请求体不能为空");
        }
        if (req.purpose() != null && !List.of("run", "verify").contains(req.purpose())) {
            throw new ApiException(400, "invalid-argument", "purpose 只能是 run 或 verify");
        }
        if (req.viewport() != null) {
            Integer w = req.viewport().width();
            Integer h = req.viewport().height();
            if (w != null && (w < 320 || w > 1920)) {
                throw new ApiException(400, "invalid-argument", "viewport.width 必须在 320~1920 之间");
            }
            if (h != null && (h < 240 || h > 1080)) {
                throw new ApiException(400, "invalid-argument", "viewport.height 必须在 240~1080 之间");
            }
        }
        if (req.idleTimeoutSeconds() != null
                && (req.idleTimeoutSeconds() < 60 || req.idleTimeoutSeconds() > 3600)) {
            throw new ApiException(400, "invalid-argument", "idleTimeoutSeconds 必须在 60~3600 之间");
        }
        if (req.recording() != null && req.recording().mode() != null
                && !"KEYFRAMES".equals(req.recording().mode())) {
            // VIDEO 是 Week4 的预留。这里必须显式拒，不能"先按 KEYFRAMES 处理"——
            // 那会让调用方以为自己拿到了视频，等到验收才发现没有。
            throw new ApiException(400, "invalid-argument",
                    "recording.mode 一期只支持 KEYFRAMES；VIDEO 是 Week4 的预留能力");
        }
    }

    private BrowserSessionEntity newEntity(String projectId, SessionDtos.CreateRequest req, Instant now) {
        BrowserSessionEntity e = BrowserSessionEntity.newSession();
        e.setId(UUID.randomUUID().toString());
        e.setProjectId(projectId);
        e.setProfileRef(req.profileRef());
        e.setCorrelationId(req.correlationId());
        e.setStatus("CREATING");
        e.setControlHolder("AGENT");
        e.setControlVersion(0);
        e.setControlChangedAt(now);
        e.setViewportWidth(req.viewport() == null || req.viewport().width() == null
                ? 1280 : req.viewport().width());
        e.setViewportHeight(req.viewport() == null || req.viewport().height() == null
                ? 720 : req.viewport().height());
        e.setAllowedDomains(req.allowedDomains() == null ? null : toJsonArray(req.allowedDomains()));
        boolean recEnabled = req.recording() == null || req.recording().enabled() == null
                || req.recording().enabled();
        e.setRecordingEnabled(recEnabled);
        e.setRecordingMode("KEYFRAMES");
        e.setRecordingStatus(recEnabled ? "RECORDING" : "DISABLED");
        e.setRecordingFrameCount(0);
        e.setScreenshotCount(0);
        e.setIdleTimeoutSeconds(req.idleTimeoutSeconds() == null ? 600 : req.idleTimeoutSeconds());
        e.setCreatedAt(now);
        e.setIdleSince(now);
        e.setLastActiveAt(now);
        return e;
    }

    /**
     * 用最小 JSON 拼装而不是引 Jackson：这里只有一层字符串数组，引 ObjectMapper
     * 反而要在 entity 里多一个非持久化依赖。域名里的引号与反斜杠必须转义，
     * 否则存进去的就不是合法 JSON，M3 读出来解析直接崩。
     */
    private static String toJsonArray(List<String> values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            String v = values.get(i) == null ? "" : values.get(i);
            sb.append('"').append(v.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return sb.append(']').toString();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
