package com.minibrowser.server.m3.web;

import com.minibrowser.server.m3.service.QueryService;
import com.minibrowser.server.m3.service.ControlService;
import com.minibrowser.server.m3.service.TaskService;
import com.minibrowser.server.m3.web.dto.M3Dtos.ConfirmRequest;
import com.minibrowser.server.m3.web.dto.M3Dtos.ConfirmResponse;
import com.minibrowser.server.m3.web.dto.M3Dtos.RunArtifactPage;
import com.minibrowser.server.m3.web.dto.M3Dtos.RunDetail;
import com.minibrowser.server.m3.web.dto.M3Dtos.RunStatusResponse;
import com.minibrowser.server.m3.web.dto.M3Dtos.RunTaskRequest;
import com.minibrowser.server.m3.web.dto.M3Dtos.RunTaskResponse;
import com.minibrowser.server.m3.web.dto.M3Dtos.StopRunRequest;
import com.minibrowser.server.m3.web.dto.M3Dtos.TakeoverResponse;
import com.minibrowser.server.m3.web.dto.M3Dtos.TaskEventPage;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * M3 运行接口（契约 §2.1–§2.7、§2.11–§2.13）。
 *
 * <p>Controller 只做参数接收、项目头校验与状态码包装；业务与校验全在
 * {@link TaskService} / {@link QueryService} / {@link ControlService}。
 * 新的 run 一律 202 受理；停机/接管/交还/确认 202 由 ControlService 完成 CAS 后返回最新状态快照。
 */
@RestController
@RequestMapping("/api/runs")
public class RunController {

    private final TaskService taskService;
    private final QueryService queryService;
    private final ControlService controlService;

    public RunController(TaskService taskService, QueryService queryService, ControlService controlService) {
        this.taskService = taskService;
        this.queryService = queryService;
        this.controlService = controlService;
    }

    /** 提交任务：POST /api/runs（202）。 */
    @PostMapping
    public ResponseEntity<RunTaskResponse> createRun(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                                                     @RequestHeader(value = "Authorization", required = false) String authorization,
                                                     @AuthenticationPrincipal Jwt jwt,
                                                     @RequestBody(required = false) RunTaskRequest request) {
        String userId = jwt == null ? null : jwt.getSubject();
        RunTaskResponse response = taskService.create(ProjectHeader.require(projectId), TaskController.bearer(authorization),
                userId, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    /** 运行状态快照：GET /api/runs/{runId}。 */
    @GetMapping("/{runId}")
    public RunDetail getRun(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                            @RequestHeader(value = "Authorization", required = false) String authorization,
                            @PathVariable("runId") String runId) {
        return queryService.getRun(ProjectHeader.require(projectId), TaskController.bearer(authorization), runId);
    }

    /** 事件增量：GET /api/runs/{runId}/events?afterSeq=&limit=。 */
    @GetMapping("/{runId}/events")
    public TaskEventPage listRunEvents(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                                       @PathVariable("runId") String runId,
                                       @RequestParam(value = "afterSeq", defaultValue = "0") int afterSeq,
                                       @RequestParam(value = "limit", required = false) Integer limit) {
        return queryService.listRunEvents(ProjectHeader.require(projectId), runId, afterSeq, limit);
    }

    /** 产物清单：GET /api/runs/{runId}/artifacts?kind&afterSeq&limit。 */
    @GetMapping("/{runId}/artifacts")
    public RunArtifactPage listRunArtifacts(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                                            @PathVariable("runId") String runId,
                                            @RequestParam(value = "kind", required = false) String kind,
                                            @RequestParam(value = "afterSeq", defaultValue = "0") int afterSeq,
                                            @RequestParam(value = "limit", required = false) Integer limit) {
        return queryService.listRunArtifacts(ProjectHeader.require(projectId), runId, kind, afterSeq, limit);
    }

    /**
     * 证据帧取图：GET /api/runs/{runId}/artifacts/content?seq=N → 302 到预签名地址（永久有效但需要 JWT）。
     *
     * <p><b>本地对象存储的地址返回同源相对路径</b>：M2 的 {@code OBJECT_STORE_PUBLIC_BASE} 可以是
     * 绝对地址（如 {@code http://localhost:8080/api}），而前端统一通过同源 {@code /api} 访问
     * （开发期由 Vite 代理，部署期由反向代理）。浏览器 fetch 带 Authorization 跟随跨源 302 时
     * 会向媒体地址发预检，但 M2 的匿名媒体端点只放行 GET、不提供 CORS 响应头，最终表现为
     * 页面上的 “Failed to fetch”。这里仅把<b>与本服务当前请求同源</b>（scheme/host/port 都一致）的
     * {@code /api/media/**} 绝对 Location 收敛为相对路径，让浏览器继续走同源代理；M2 或
     * {@code OBJECT_STORE_PUBLIC_BASE} 部署在其它域名/端口（跨源）时，绝对地址原样保留，否则会把
     * 浏览器指向 M3 自身并不存在的媒体路径；MinIO 等外部预签名地址同样保持原样。
     *
     * <p>相对 Location 由浏览器按“发起该请求的 URL”解析，所以只要目标绝对地址与当前请求同源，
     * 改写为相对路径后解析出的仍是同一个 origin；不同源时绝不改写。
     */
    @GetMapping("/{runId}/artifacts/content")
    public ResponseEntity<Void> resolveArtifactContent(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                                                       @RequestHeader(value = "Authorization", required = false) String authorization,
                                                       @PathVariable("runId") String runId,
                                                       @RequestParam(value = "seq", required = false) Integer seq,
                                                       HttpServletRequest request) {
        if (seq == null) {
            throw M3ApiException.invalidArgument("seq 必填");
        }
        String location = queryService.resolveArtifactLocation(ProjectHeader.require(projectId),
                TaskController.bearer(authorization), runId, seq);
        if (location == null || location.isBlank()) {
            throw new M3ApiException(404, "artifact-not-found", "产物不存在或预签名地址不可用");
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(browserReachableLocation(location, selfOrigin(request)))
                .build();
    }

    /**
     * 仅当绝对地址与本服务当前请求同源（scheme/host/port 一致）且路径是本地媒体端点
     * {@code /api/media/**} 时转成相对路径（保留 raw path 与 query，例如预签名参数）；
     * 外域（其它 host 或其它端口，含 http/https 互异）、非 http(s)、已是相对地址、以及外部对象存储
     * 预签名地址一律原样返回。
     *
     * @param location    产物预签名地址
     * @param selfOrigin  当前请求到达本服务时使用的 origin，例如 {@code http://localhost:8080}；
     *                    为空或不可解析时不改写（保守处理，绝不把外域地址误收敛到本服务）
     */
    static URI browserReachableLocation(String location, String selfOrigin) {
        URI uri = URI.create(location);
        if (!uri.isAbsolute()
                || uri.isOpaque()
                || uri.getRawAuthority() == null
                || uri.getRawUserInfo() != null
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getRawPath() == null
                || !uri.getRawPath().startsWith("/api/media/")
                || selfOrigin == null
                || selfOrigin.isBlank()) {
            return uri;
        }
        URI expected;
        try {
            expected = URI.create(selfOrigin.trim());
        } catch (IllegalArgumentException ex) {
            return uri;
        }
        if (!sameOrigin(uri, expected)) {
            return uri;
        }
        String query = uri.getRawQuery();
        return URI.create(uri.getRawPath() + (query == null || query.isEmpty() ? "" : "?" + query));
    }

    private static boolean sameOrigin(URI a, URI b) {
        if (a.getScheme() == null || b.getScheme() == null || !a.getScheme().equalsIgnoreCase(b.getScheme())) {
            return false;
        }
        String hostA = a.getHost();
        String hostB = b.getHost();
        if (hostA == null || hostB == null || hostA.isEmpty() || hostB.isEmpty()) {
            return false;
        }
        return hostA.equalsIgnoreCase(hostB) && effectivePort(a) == effectivePort(b);
    }

    private static int effectivePort(URI uri) {
        int port = uri.getPort();
        if (port != -1) {
            return port;
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /**
     * 当前请求到达本服务时的 origin（scheme://host[:port]），与 {@code Location} 相对路径的解析基准一致。
     * 默认端口不写端口号；取不到 host 时返回 null（调用方保守地不改写）。
     */
    private static String selfOrigin(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String scheme = request.getScheme();
        String host = request.getServerName();
        if (scheme == null || scheme.isBlank() || host == null || host.isBlank()) {
            return null;
        }
        String hostPart = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
        int port = request.getServerPort();
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        return scheme + "://" + hostPart + (port <= 0 || defaultPort ? "" : ":" + port);
    }

    // ------------------------------------------------------------------ 运行控制（202）

    /** 停止：POST /api/runs/{runId}/stop（202）。 */
    @PostMapping("/{runId}/stop")
    public ResponseEntity<RunStatusResponse> stopRun(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                                                     @PathVariable("runId") String runId,
                                                     @RequestBody(required = false) StopRunRequest request) {
        RunStatusResponse response = controlService.stop(ProjectHeader.require(projectId), runId,
                request == null ? new StopRunRequest("user") : request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    /** 人工接管：POST /api/runs/{runId}/takeover（202）。 */
    @PostMapping("/{runId}/takeover")
    public ResponseEntity<TakeoverResponse> takeoverRun(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                                                        @RequestHeader(value = "Authorization", required = false) String authorization,
                                                        @PathVariable("runId") String runId) {
        TakeoverResponse response = controlService.takeover(ProjectHeader.require(projectId),
                TaskController.bearer(authorization), runId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    /** 交还控制权：POST /api/runs/{runId}/return（202）。 */
    @PostMapping("/{runId}/return")
    public ResponseEntity<RunStatusResponse> returnControl(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                                                           @RequestHeader(value = "Authorization", required = false) String authorization,
                                                           @PathVariable("runId") String runId) {
        RunStatusResponse response = controlService.returnControl(ProjectHeader.require(projectId),
                TaskController.bearer(authorization), runId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    /** 确认门决定：POST /api/runs/{runId}/confirm（202）。 */
    @PostMapping("/{runId}/confirm")
    public ResponseEntity<ConfirmResponse> confirmRun(@RequestHeader(value = "X-Project-Id", required = false) String projectId,
                                                      @RequestHeader(value = "Authorization", required = false) String authorization,
                                                      @PathVariable("runId") String runId,
                                                      @RequestBody(required = false) ConfirmRequest request) {
        ConfirmResponse response = controlService.confirm(ProjectHeader.require(projectId),
                TaskController.bearer(authorization), runId, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }
}
