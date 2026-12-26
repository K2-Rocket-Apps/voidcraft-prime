package dev.voidcraft.bootstrap;

import dev.voidcraft.bootstrap.match.ServerTickCost;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.List;
import java.util.Optional;

/** Measures each whole server tick, for whoever asks at the end of it. Server thread only. */
final class ServerTickMeter {

    private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
    private final List<GarbageCollectorMXBean> collectors = ManagementFactory.getGarbageCollectorMXBeans();
    private boolean started;
    private long wall;
    private long cpu;
    private long gc;

    void start() {
        started = true;
        wall = System.nanoTime();
        cpu = cpuNanos();
        gc = gcMillis();
    }

    /** @return what the tick has cost so far, or empty when its start was not seen */
    Optional<ServerTickCost> read() {
        if (!started) {
            return Optional.empty();
        }
        long used = cpuNanos();
        return Optional.of(new ServerTickCost(System.nanoTime() - wall, used < 0 ? -1L : used - cpu,
                gcMillis() - gc));
    }

    private long cpuNanos() {
        return threads.isCurrentThreadCpuTimeSupported() ? threads.getCurrentThreadCpuTime() : -1L;
    }

    private long gcMillis() {
        long total = 0L;
        for (GarbageCollectorMXBean collector : collectors) {
            total += Math.max(0L, collector.getCollectionTime());
        }
        return total;
    }
}
