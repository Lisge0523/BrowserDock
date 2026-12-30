package com.minibrowser.server.m3.run;

import com.minibrowser.server.m3.support.RunLocks;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThat;

class RunLockCapacityTest {
    @Test
    void monitorsHaveStableIdentityAndBoundedCapacity() {
        RunLocks locks = new RunLocks();
        var objects = new HashSet<>();
        var registry = new RunRegistry();
        var first = registry.stateLock("one");
        registry.register("one");
        registry.unregister("one");
        for (int i = 0; i < 100_000; i++) objects.add(locks.forRun("run-" + i));
        assertThat(objects.size()).isBetween(2, 1024);
        assertThat(registry.stateLock("one")).isSameAs(first);
        assertThat(locks.forRun("run-0")).isSameAs(locks.forRun(new String("run-0")));
        assertThat(locks.forRun("one")).isNotSameAs(first);
    }
}
