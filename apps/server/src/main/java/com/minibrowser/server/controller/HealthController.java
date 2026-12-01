package com.minibrowser.server.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 健康检查接口，供 CI 与 docker-compose 探活。
 * 边界：只返回静态状态，不查数据库，避免基础设施未就绪时健康检查假失败。
 */
@RestController
@RequestMapping("/api/health")
public class HealthController {

    @GetMapping
    public Map<String, Object> health() {
        return Map.of(
                "status", "UP",
                "service", "server",
                "phase", "skeleton"
        );
    }
}
