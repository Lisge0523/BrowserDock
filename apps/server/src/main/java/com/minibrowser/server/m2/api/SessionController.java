package com.minibrowser.server.m2.api;

import com.minibrowser.server.m2.service.SessionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * C2 会话的 HTTP 面。已接上的操作：create / get / list / stop / observation。
 * 还差 {@code act}、{@code snapshots}、{@code control}、{@code ws-ticket}——那些要等
 * 控制权 CAS 和 WS 起来，同样不占位：返假数据比没有这个接口更糟，调用方会以为它已经能用。
 *
 * <p>Controller 里**没有任何业务判断**：不校验状态、不算容量、不碰数据库。
 * 那些全在 {@link SessionService}。这里只做三件事：取 X-Project-Id、转发、包装状态码。
 */
@RestController
@RequestMapping("/api/sessions")
public class SessionController {

    private final SessionService sessions;

    public SessionController(SessionService sessions) {
        this.sessions = sessions;
    }

    /**
     * 创建会话。
     *
     * <p>{@code X-Project-Id} 缺失返回 403 而不是 400：契约的 {@code ProjectId} 参数
     * 注释写清了——缺头和越权在客户端看来是同一件事（"你没资格"),而 400 会让调用方
     * 去改请求体，改到天亮也没用。
     */
    @PostMapping
    public ResponseEntity<SessionDtos.SessionResponse> create(
            @RequestHeader(value = "X-Project-Id", required = false) String projectId,
            @RequestBody(required = false) SessionDtos.CreateRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(sessions.create(requireProject(projectId), req));
    }

    @GetMapping
    public SessionDtos.SessionList list(
            @RequestHeader(value = "X-Project-Id", required = false) String projectId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return sessions.list(requireProject(projectId), status, page, size);
    }

    @GetMapping("/{sessionId}")
    public SessionDtos.SessionResponse get(
            @RequestHeader(value = "X-Project-Id", required = false) String projectId,
            @PathVariable String sessionId) {
        return sessions.get(requireProject(projectId), sessionId);
    }

    /**
     * 取一次观察。**不续期空闲计时**——轮询这个接口不等于会话活跃，
     * 详细原因写在 {@code SessionService.observe} 的注释里。
     */
    @GetMapping("/{sessionId}/observation")
    public ObservationDtos.Observation observe(
            @RequestHeader(value = "X-Project-Id", required = false) String projectId,
            @PathVariable String sessionId) {
        return sessions.observe(requireProject(projectId), sessionId);
    }

    /** 幂等：重复调用返 202，已 STOPPED 也不报错（契约 stopSession 的 description 原文）。 */
    @PostMapping("/{sessionId}/stop")
    public ResponseEntity<Void> stop(
            @RequestHeader(value = "X-Project-Id", required = false) String projectId,
            @PathVariable String sessionId) {
        sessions.stop(requireProject(projectId), sessionId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }

    private static String requireProject(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            throw new ApiException(403, "project-mismatch",
                    "缺少 X-Project-Id 请求头。会话按项目隔离，没有这个头无法判断归属");
        }
        return projectId;
    }
}
