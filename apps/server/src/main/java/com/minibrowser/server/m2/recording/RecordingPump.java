package com.minibrowser.server.m2.recording;

import com.minibrowser.server.m2.storage.ObjectStore;
import com.minibrowser.server.m2.worker.WorkerGateway;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 采帧泵：给每个正在录的会话按它的 fps 拍关键帧、写进对象存储。
 *
 * <h2>为什么是"server 拉"而不是"worker 推"</h2>
 * 和 {@link com.minibrowser.server.m2.ws.WsFramePump} 同一个理由：Playwright Java 版没有
 * screencast API，帧源只能是"在会话线程上跑截图循环"。既然本来就是周期性的，放在 server 侧
 * 用 HTTP 拉比让 worker 反连 server 少一层连接管理。取图走的就是 {@code /snapshots} 用的那条
 * {@code /internal/sessions/{id}/screenshot}，没有为录像新开一个 worker 接口。
 *
 * <h2>代价：和 WS 帧通道抢同一条会话线程</h2>
 * 一个会话的 Playwright 操作全排在一条单线程上。实时通道 10fps + 录像 2fps 已经接近
 * 720p Chromium 截图能力的上限，所以 act/observe 会被挤、画面会卡——**这是设计内现象**，
 * 反过来（让 act 等帧）会把一次点击的延迟绑到帧率上，那才是不可接受的。
 *
 * <h2>单帧失败不升级成整条录像失败</h2>
 * 页面正在导航、渲染超时、worker 恰好重启，都会让这一格没图。这时**跳过这一格**
 * 而不是把 {@code recording_status} 打成 FAILED：丢几格的关键帧还能回放，
 * 而打上 FAILED 等于告诉 M4"这条录像没用了"，它连时间轴都不会去读。
 * 真的一格都拍不到时，清单会是空数组——契约明确允许（"空清单合法，0 帧仍可为 READY"），
 * 而 {@code frameCount=0} 会把这件事如实告诉调用方。
 */
@Component
public class RecordingPump {

    private static final Logger log = LoggerFactory.getLogger(RecordingPump.class);

    private final RecordingRegistry registry;
    private final WorkerGateway worker;
    private final ObjectStore store;
    private final int quality;

    private final ExecutorService pool;

    public RecordingPump(RecordingRegistry registry,
                          WorkerGateway worker,
                          ObjectStore store,
                          @Value("${app.m2.recording.frame-quality:60}") int quality,
                          @Value("${app.m2.max-sessions:4}") int maxSessions) {
        this.registry = registry;
        this.worker = worker;
        this.store = store;
        this.quality = quality;
        int threads = Math.max(1, maxSessions);
        // 线程数按"同时在录的会话数上限"给：截图是阻塞 IO（一次几十到几百毫秒），
        // 两个线程撑不起 4 个会话各 2fps 的稳态，表现是"配了 2fps 实际只有 1fps"。
        this.pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "m2-recording-pump");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 调度节拍。**这里只判断"该不该拍"，拍图丢进池子里**：{@code @EnableScheduling} 默认
     * 只有一个线程，把阻塞的 HTTP 放进来会连带把心跳和对象清理一起拖住。
     *
     * <p>100ms 的节拍是为了支持契约允许的上限 fps=10；实际每会话的帧率由
     * {@link RecordingRecorder#due} 按各自配置的间隔判断。
     */
    @Scheduled(fixedDelayString = "${app.m2.recording.tick-ms:100}")
    public void tick() {
        long now = System.currentTimeMillis();
        for (RecordingRecorder rec : registry.active()) {
            if (!rec.due(now) || !rec.tryBeginCapture()) {
                continue;
            }
            pool.submit(() -> capture(rec, now));
        }
    }

    private void capture(RecordingRecorder rec, long capturedAtMillis) {
        try {
            // 偏移先定、再截图：见 RecordingRecorder.reserveOffset 的注释。
            long offsetMs = rec.reserveOffset(capturedAtMillis);
            byte[] jpeg = worker.snapshot(rec.sessionId(), quality);
            if (jpeg == null || jpeg.length == 0) {
                // 页面在导航 / 渲染超时。不写空文件——那会在清单里留下一个永远裂图的帧。
                return;
            }
            if (!rec.isActive()) {
                // 会话在截图这段时间里被 stop 了。此时清单已经按目录重算过（或者马上要算），
                // 再写进去就是一份清单之外的孤儿文件，frameCount 也会和 frames.length 对不上。
                return;
            }
            String key = store.putAt(RecordingKeys.frame(rec.sessionId(), offsetMs), jpeg, "image/jpeg");
            rec.commit();
            if (log.isTraceEnabled()) {
                log.trace("M2 会话 {} 录像帧 {}（offsetMs={}，{} 字节）", rec.sessionId(), key, offsetMs, jpeg.length);
            }
        } catch (RuntimeException e) {
            // 一次取图失败（worker 挂了、会话没了、磁盘满）不该变成一条 ERROR 噪音。
            // 会话真的没了的话，stop / 空闲回收会接管，录像照常收尾。
            log.debug("M2 会话 {} 录像帧跳过: {}", rec.sessionId(), e.toString());
        } finally {
            rec.endCapture();
        }
    }

    @PreDestroy
    void shutdown() {
        // 不 shutdownNow：正在写的那一帧写完比丢掉好，而且池子里没有会永久阻塞的任务
        // （HTTP 客户端自带超时）。等它自然结束。
        pool.shutdown();
    }
}
