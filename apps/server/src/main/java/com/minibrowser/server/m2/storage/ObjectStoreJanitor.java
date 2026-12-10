package com.minibrowser.server.m2.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Set;

/**
 * 定时把过期的截图对象删掉。
 *
 * <p>**为什么这件事必须有人做**：契约里 {@code Screenshot.key} 写「24h 生命周期」、
 * {@code /media/{key}} 的 404 写「已过 24h 生命周期被清理」。如果代码里没人删，
 * 这两句话就是假的——M3 会按「24 小时后查不到」设计回查逻辑，等 Week2 真去查历史
 * 才发现文件还在（或者反过来，我们某天补上删除、他们的历史全断）。
 * 契约承诺了回收，就得有回收的代码，光写文档不算。
 *
 * <p>**为什么是 1 小时跑一次、而不是 24 小时跑一次**：真正要保证的是「不会无限增长」，
 * 不是「第 24 小时那一刻必须精确消失」。跑得比生命周期密，单次要删的量就小，
 * 不会出现"每天某一刻磁盘抖动一下"；而且某一次跑失败（磁盘忙、文件被占），
 * 一小时内还会再试，不用等到明天。
 *
 * <p>**不在启动时立刻跑**：{@code initialDelay} 给 5 分钟，避开启动高峰——
 * 启动那几秒是容器最容易被人盯着的时刻，没必要跟它抢磁盘 IO。
 *
 * <p>**异常必须自己吞掉**：{@code @Scheduled} 的方法抛异常，Spring 会记日志并继续
 * 下一次调度，但异常一路冒到默认处理器会打一大堆堆栈。清理失败不是故障，
 * 下一轮再来就是——所以这里 catch 住、只记一行 warn。
 */
@Component
public class ObjectStoreJanitor {

    private static final Logger log = LoggerFactory.getLogger(ObjectStoreJanitor.class);

    /**
     * 永不清理的 key 前缀。存证帧（C4 {@code /snapshots}）的 key 形如
     * {@code snap-<sessionId>-<label>-<uuid>.jpg}，按契约要「永久保留」。
     *
     * <p>写成常量而不是配置，是因为它对应的是契约语义，不是运维口味：
     * 把它配成可关的开关，等于给了"某天有人改个环境变量就把全组证据删光"的机会。
     */
    private static final Set<String> PERMANENT_PREFIXES = Set.of("snap-");

    private final ObjectStore store;
    private final long retentionHours;

    public ObjectStoreJanitor(ObjectStore store,
                              @Value("${app.m2.objectstore.retention-hours:24}") long retentionHours) {
        this.store = store;
        this.retentionHours = retentionHours;
    }

    @Scheduled(
            initialDelayString = "${app.m2.objectstore.cleanup-initial-delay-ms:300000}",
            fixedDelayString = "${app.m2.objectstore.cleanup-interval-ms:3600000}")
    public void purgeExpired() {
        try {
            int deleted = store.cleanupOlderThan(Duration.ofHours(retentionHours), PERMANENT_PREFIXES);
            if (deleted > 0) {
                // 只在真的删了东西时打 INFO：一小时一条「删了 0 个」会把有用的日志淹掉
                log.info("M2 对象存储清理完成：删除 {} 个超过 {}h 的对象", deleted, retentionHours);
            }
        } catch (RuntimeException e) {
            log.warn("M2 对象存储清理失败，下一轮重试: {}", e.toString());
        }
    }
}
