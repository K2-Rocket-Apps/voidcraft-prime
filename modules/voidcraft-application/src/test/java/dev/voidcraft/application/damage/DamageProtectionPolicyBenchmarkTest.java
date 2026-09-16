package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Reports the isolated cost of the configured claim lookup used twice per admitted hit. */
class DamageProtectionPolicyBenchmarkTest {

    private static final int WARMUP = 100_000;
    private static final int MEASURED = 1_000_000;

    @Test
    void configuredOwnerLookupReportsTimeAndAllocationAgainstAllowAll() {
        ShipKey target = new ShipKey(1L);
        ActorKey owner = new ActorKey(11L);
        DamageHit hit = DamageProtectionPoliciesTest.hitForBenchmark(target, owner);
        DamageClaimRegistry claims = new DamageClaimRegistry();
        claims.replace(Map.of(target, new DamageClaim(owner, Set.of())));
        ProtectionPolicy configured = DamageProtectionPolicies.configured(claims);
        ProtectionPolicy allowAll = ProtectionPolicy.ALLOW_ALL;

        exercise(configured, hit, WARMUP);
        exercise(allowAll, hit, WARMUP);
        Measurement configuredFirst = measure(configured, hit);
        Measurement allowAllSecond = measure(allowAll, hit);
        Measurement allowAllFirst = measure(allowAll, hit);
        Measurement configuredSecond = measure(configured, hit);

        assertEquals(MEASURED, configuredFirst.allowed());
        assertEquals(MEASURED, configuredSecond.allowed());
        System.out.println("issue-120-policy-lookup-benchmark host=" + System.getProperty("os.name")
                + " jvm=" + System.getProperty("java.version")
                + " measured=" + MEASURED
                + " allowAllNsPerEval=" + averageNanos(allowAllFirst, allowAllSecond)
                + " configuredNsPerEval=" + averageNanos(configuredFirst, configuredSecond)
                + " allowAllBytesPerEval=" + averageBytes(allowAllFirst, allowAllSecond)
                + " configuredBytesPerEval=" + averageBytes(configuredFirst, configuredSecond));
    }

    private static Measurement measure(ProtectionPolicy policy, DamageHit hit) {
        long allocationBefore = allocatedBytes();
        long started = System.nanoTime();
        int allowed = exercise(policy, hit, MEASURED);
        long elapsed = System.nanoTime() - started;
        long allocationAfter = allocatedBytes();
        long allocated = allocationBefore < 0L || allocationAfter < 0L
                ? -1L : allocationAfter - allocationBefore;
        return new Measurement(elapsed, allocated, allowed);
    }

    private static int exercise(ProtectionPolicy policy, DamageHit hit, int count) {
        int allowed = 0;
        for (int index = 0; index < count; index++) {
            if (policy.evaluate(hit).allowed()) {
                allowed++;
            }
        }
        return allowed;
    }

    private static long averageNanos(Measurement first, Measurement second) {
        return (first.nanos() + second.nanos()) / (2L * MEASURED);
    }

    private static long averageBytes(Measurement first, Measurement second) {
        if (first.bytes() < 0L || second.bytes() < 0L) {
            return -1L;
        }
        return (first.bytes() + second.bytes()) / (2L * MEASURED);
    }

    private static long allocatedBytes() {
        java.lang.management.ThreadMXBean standard = ManagementFactory.getThreadMXBean();
        try {
            Class<?> extended = allocationInterface(standard);
            if (extended == null
                    || !(Boolean) extended.getMethod("isThreadAllocatedMemorySupported")
                    .invoke(standard)) {
                return -1L;
            }
            if (!(Boolean) extended.getMethod("isThreadAllocatedMemoryEnabled")
                    .invoke(standard)) {
                extended.getMethod("setThreadAllocatedMemoryEnabled", boolean.class)
                        .invoke(standard, true);
            }
            return (Long) extended.getMethod("getThreadAllocatedBytes", long.class)
                    .invoke(standard, Thread.currentThread().getId());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return -1L;
        }
    }

    private static Class<?> allocationInterface(java.lang.management.ThreadMXBean bean) {
        for (Class<?> candidate : bean.getClass().getInterfaces()) {
            try {
                candidate.getMethod("getThreadAllocatedBytes", long.class);
                candidate.getMethod("isThreadAllocatedMemorySupported");
                candidate.getMethod("isThreadAllocatedMemoryEnabled");
                candidate.getMethod("setThreadAllocatedMemoryEnabled", boolean.class);
                return candidate;
            } catch (NoSuchMethodException unsupported) {
                // Try the next optional management capability.
            }
        }
        return null;
    }

    private record Measurement(long nanos, long bytes, int allowed) {
    }
}
