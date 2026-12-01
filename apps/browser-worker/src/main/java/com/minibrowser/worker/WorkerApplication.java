package com.minibrowser.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 浏览器 Worker 入口。
 * 边界：一容器一浏览器进程；本服务只管浏览器生命周期与帧推送，
 * 不做 Agent 决策（归 server），不做录像剪辑（归 M4）。
 */
@SpringBootApplication
public class WorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(WorkerApplication.class, args);
    }
}
