package com.minibrowser.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Agent 任务服务 + 云浏览器控制面入口。
 *
 * <p>{@code @EnableScheduling} 是给 {@link com.minibrowser.server.m2.storage.ObjectStoreJanitor}
 * 用的：它每小时把过期的截图对象删掉，兑现契约里「{@code Screenshot.key} 24h 生命周期」
 * 那句承诺。
 *
 * <p>打开这个开关意味着**以后任何人加一个 {@code @Scheduled} 方法都会自动生效**，
 * 不用再回来改这里。这是好事，但要心里有数：写 {@code @Scheduled} 就等于写了一段
 * 会自己跑起来的代码——务必确认它幂等、能容忍单次失败、不会因为一次异常就停摆。
 */
@SpringBootApplication
@EnableScheduling
public class ServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ServerApplication.class, args);
    }
}
