package com.minibrowser.server.m3.support;

import java.util.Arrays;
import java.util.Objects;

/**
 * 每一层各自持有固定数量的锁。相同 run 始终使用同一个监视器，不保留运行 ID。
 * 不在任务结束时删除锁，避免仍在等待的线程与新请求使用不同的监视器。
 */
public final class RunLocks {
    private final Object[] monitors = new Object[1024];

    public RunLocks() {
        Arrays.setAll(monitors, i -> new Object());
    }

    public Object forRun(String id) {
        int hash = Objects.hashCode(id);
        return monitors[(hash ^ (hash >>> 16)) & (monitors.length - 1)];
    }
}
