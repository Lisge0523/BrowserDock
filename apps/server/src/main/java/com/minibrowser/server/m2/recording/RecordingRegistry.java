package com.minibrowser.server.m2.recording;

import com.minibrowser.server.m2.storage.ObjectStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 谁正在录。给采帧泵 {@link RecordingPump} 用的"活列表"，**不是时间轴的真源**。
 *
 * <p>时间轴的真源是对象存储里那批 key 带 offsetMs 的帧（{@link #frames} 就是列目录重建的）。
 * 所以这个登记表丢了也不会丢数据：进程重启之后
 * <ol>
 *   <li>已经落盘的帧一帧不少（key 自解释）；</li>
 *   <li>清单由 {@code RecordingService.finish} 在会话结束时从目录重算，
 *       用的是磁盘上真实存在的东西，而不是"内存里记着写了哪些"；</li>
 *   <li>恢复靠 {@code RecordingService.recover()} 在启动时对 READY 会话重新 {@link #begin}。</li>
 * </ol>
 *
 * <p>把这三件事拆开是有意的：如果帧列表只活在内存里，"重启"就成了一个会静默吃掉录像的事件，
 * 而静默吃数据是最难被发现的一类 bug——它不报错，只是若干天后有人在答辩现场点开录像。
 */
@Component
public class RecordingRegistry {

    private static final Logger log = LoggerFactory.getLogger(RecordingRegistry.class);

    private final ObjectStore store;
    private final Map<String, RecordingRecorder> active = new ConcurrentHashMap<>();

    public RecordingRegistry(ObjectStore store) {
        this.store = store;
    }

    /**
     * 开始录（或重启后接着录）。
     *
     * <p>不管是不是重启都先列一遍目录：会话是新建的时候前缀下本来就没东西，这次列目录
     * 是空的、成本可忽略；而重启的场景下它正好把计数和最后一帧的偏移接上。
     * 两条路径走同一段代码，就不存在"恢复逻辑只有重启才会跑到、于是没人测过"的问题。
     */
    public RecordingRecorder begin(String projectId, String sessionId, Instant startedAt, int fps) {
        RecordingRecorder recorder = new RecordingRecorder(sessionId, projectId, startedAt, fps);
        List<RecordingManifest.Frame> existing = frames(sessionId);
        if (!existing.isEmpty()) {
            long maxOffset = existing.get(existing.size() - 1).offsetMs();
            recorder.restore(existing.size(), maxOffset);
            log.info("M2 会话 {} 续录：已有 {} 帧，最后一帧 offsetMs={}", sessionId, existing.size(), maxOffset);
        }
        active.put(sessionId, recorder);
        return recorder;
    }

    /** 停止接新帧。返回被摘下来的那个（可能为 null，比如进程重启过）。 */
    public RecordingRecorder close(String sessionId) {
        RecordingRecorder recorder = active.remove(sessionId);
        if (recorder != null) {
            recorder.deactivate();
        }
        return recorder;
    }

    public RecordingRecorder get(String sessionId) {
        return active.get(sessionId);
    }

    public Collection<RecordingRecorder> active() {
        return active.values();
    }

    /**
     * 从对象存储重算时间轴：列前缀 → 反解 offsetMs → 排序。
     *
     * <p>不缓存。清单是 30 天里都可能被读的东西，缓存它等于多一份能和对象存储分叉的副本；
     * 而这里的调用频率（一次 stop、每次 /frames 分页、启动恢复）都不值得为它引入失效逻辑。
     */
    public List<RecordingManifest.Frame> frames(String sessionId) {
        List<String> keys;
        try {
            keys = store.list(RecordingKeys.framePrefix(sessionId));
        } catch (RuntimeException e) {
            // 列不出来按 0 帧处理，但要说清楚原因：否则"录像 0 帧"会被当成"没录"，
            // 而真相是存储读不了。
            log.warn("M2 会话 {} 列录像帧失败，按 0 帧继续: {}", sessionId, e.toString());
            return List.of();
        }
        List<RecordingManifest.Frame> frames = new ArrayList<>(keys.size());
        for (String key : keys) {
            OptionalLong offset = RecordingKeys.parseOffset(sessionId, key);
            if (offset.isPresent()) {
                frames.add(new RecordingManifest.Frame(offset.getAsLong(), key));
            }
        }
        frames.sort(Comparator.comparingLong(RecordingManifest.Frame::offsetMs));
        return frames;
    }
}
