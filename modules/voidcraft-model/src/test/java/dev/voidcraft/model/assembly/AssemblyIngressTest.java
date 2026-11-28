package dev.voidcraft.model.assembly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AssemblyIngressTest {
    @Test void limitsRequestsAndBoundsOutstandingWork() {
        var gate = new AssemblyIngress();
        var player = UUID.randomUUID();
        var first = gate.acquire(player, 1_000_000_000L).orElseThrow();
        assertTrue(gate.acquire(player, 2_000_000_000L).isEmpty());
        gate.release(first);
        assertTrue(gate.acquire(player, 1_100_000_000L).isEmpty());
        var next = gate.acquire(player, 1_250_000_000L).orElseThrow();
        gate.remove(player);
        var reconnected = gate.acquire(player, 1_250_000_001L).orElseThrow();
        gate.release(next);
        assertTrue(gate.acquire(player, 2_000_000_000L).isEmpty());
        gate.release(reconnected);
        assertTrue(gate.acquire(player, 2_000_000_000L).isPresent());
    }
    @Test void simultaneousRequestsScheduleOnlyOne() throws Exception {
        var gate = new AssemblyIngress();
        var player = UUID.randomUUID();
        var admitted = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 100; i++) {
            pool.submit(() -> { if (gate.acquire(player, 1_000_000_000L).isPresent()) admitted.incrementAndGet(); });
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        assertEquals(1, admitted.get());
    }
}
