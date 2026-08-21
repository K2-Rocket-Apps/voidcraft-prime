package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Bounded-work measurement on canonical and pathological hulls.
 *
 * <p>ADR-0003 D1 reserves absolute phase budgets for the unregistered reference server, so the
 * assertions here are the ones that hold on any host: visit counts, mutation units, and the
 * relationship between the pathological case and the canonical one. The wall-clock percentiles
 * are <em>reported</em> — with warm-up, iteration count, and host context — so the verification
 * record carries a real measurement rather than a Big-O claim, but nothing fails on a timing.
 */
class DamagePipelineBenchmarkTest {

    private static final int WARMUP = 200;
    private static final int MEASURED = 2000;
    private static final DamageBudget S = DamageBudget.forTier(DamageTier.S);

    @Test
    @DisplayName("canonical and pathological hulls stay inside the documented visit and unit caps")
    void boundedOnEveryFixture() {
        Measurement ray = measure("ray-8", rayThroughPlates(8));
        Measurement blast = measure("blast-r3", blastIntoCube(3, 3));
        Measurement pathological = measure("blast-r16-dense", blastIntoCube(16, 16));
        Measurement bar = measure("bar-cut-600", cutLongBar(600));

        // Every plan is inside the tier's maximum single plan, pathological included.
        for (Measurement measurement : List.of(ray, blast, pathological, bar)) {
            assertTrue(measurement.units <= S.maxSinglePlan(),
                    measurement.name + " produced " + measurement.units + " units");
            assertTrue(measurement.dirtyCells <= S.maxSinglePlan(),
                    measurement.name + " dirtied " + measurement.dirtyCells + " cells");
            assertTrue(measurement.splitVisited <= DamageConfig.defaults(DamageTier.S)
                            .partitionVisitBudget(),
                    measurement.name + " visited " + measurement.splitVisited + " cells");
            assertTrue(measurement.sampledCells
                            <= DamageConfig.defaults(DamageTier.S).maxScanCellsPerHit()
                                    + DamageConfig.defaults(DamageTier.S).partitionVisitBudget() * 7,
                    measurement.name + " performed an unbounded number of hull samples");
        }
        // The radius-16 ball contains 17077 cells; the cap is what keeps the plan at 96.
        assertEquals(S.maxSinglePlan(), pathological.units);
        assertEquals(8, ray.units);
        // A resolve that stopped with energy still in hand, and cells it was not allowed to look
        // at, says so. Without this an operator cannot tell a clipped blast from a complete one.
        assertTrue(pathological.truncated, "the pathological blast dropped in-range work silently");
        assertTrue(blast.truncated, "the radius-3 blast into solid matter is unit-capped");
        assertFalse(bar.truncated, "a one-cell cut that spends its energy is not truncated");

        System.out.println("issue-24-benchmark host=" + System.getProperty("os.name")
                + " arch=" + System.getProperty("os.arch")
                + " cpus=" + Runtime.getRuntime().availableProcessors()
                + " jvm=" + System.getProperty("java.version")
                + " warmup=" + WARMUP + " measured=" + MEASURED);
        for (Measurement measurement : List.of(ray, blast, pathological, bar)) {
            System.out.println("issue-24-benchmark " + measurement);
        }
    }

    /**
     * Times the P7 resolve alone.
     *
     * <p>The hull is built once, outside the clock, because a fixture that rebuilds 35937 cells
     * per iteration measures {@code LinkedHashMap.put} rather than the pipeline. Each iteration
     * opens a fresh tick and uses a fresh sequence so neither the rate limit nor the replay
     * watermark turns later iterations into refusals — which would time the wrong thing.
     */
    private static Measurement measure(String name, Scenario scenario) {
        Fixture fixture = scenario.build();
        for (int i = 0; i < WARMUP; i++) {
            run(fixture, scenario, i + 1L);
        }
        long[] nanos = new long[MEASURED];
        long[] allocated = new long[MEASURED];
        Sample last = null;
        for (int i = 0; i < MEASURED; i++) {
            long sequence = WARMUP + i + 1L;
            fixture.pipeline.beginTick(new TickStamp(sequence));
            dev.voidcraft.model.damage.DamageHit hit = scenario.hit(fixture, sequence);
            int samplesBefore = fixture.hull.sampleCount();
            long allocationBefore = allocatedBytes();
            long start = System.nanoTime();
            DamageResult<DamagePlan> resolved = fixture.pipeline.resolve(DamageOrigin.SERVER, hit);
            nanos[i] = System.nanoTime() - start;
            long allocationAfter = allocatedBytes();
            allocated[i] = allocationBefore < 0L || allocationAfter < 0L
                    ? -1L : allocationAfter - allocationBefore;
            DamagePlan plan = resolved.orElseThrow();
            last = new Sample(plan.mutationUnits(), plan.dirtyCells().size(),
                    plan.split().cellsVisited(), fixture.hull.sampleCount() - samplesBefore,
                    plan.truncated(), checksum(plan));
        }
        Fixture control = scenario.build();
        control.pipeline.beginTick(new TickStamp(1L));
        DamagePlan repeated = control.pipeline.resolve(
                DamageOrigin.SERVER, scenario.hit(control, 1L)).orElseThrow();
        assertEquals(last.checksum, checksum(repeated), name + " checksum drifted");
        long[] sorted = nanos.clone();
        java.util.Arrays.sort(sorted);
        long[] sortedAllocated = allocated.clone();
        java.util.Arrays.sort(sortedAllocated);
        return new Measurement(
                name,
                last.units,
                last.dirtyCells,
                last.splitVisited,
                last.sampledCells,
                last.truncated,
                last.checksum,
                sorted[0],
                sorted[(int) (MEASURED * 0.5)],
                sorted[(int) (MEASURED * 0.95)],
                sorted[MEASURED - 1],
                sortedAllocated[(int) (MEASURED * 0.5)],
                sortedAllocated[(int) (MEASURED * 0.95)]);
    }

    private static void run(Fixture fixture, Scenario scenario, long sequence) {
        fixture.pipeline.beginTick(new TickStamp(sequence));
        fixture.pipeline.resolve(DamageOrigin.SERVER, scenario.hit(fixture, sequence)).orElseThrow();
    }

    private static long checksum(DamagePlan plan) {
        long hash = 0xcbf29ce484222325L;
        for (BlockCell cell : plan.dirtyCells()) {
            hash = mix(hash, cell.x());
            hash = mix(hash, cell.y());
            hash = mix(hash, cell.z());
        }
        for (var change : plan.integrityChanges()) {
            hash = mix(hash, change.before());
            hash = mix(hash, change.after());
        }
        hash = mix(hash, plan.energy().incoming());
        hash = mix(hash, plan.energy().shieldAbsorbed());
        hash = mix(hash, plan.energy().armorSpent());
        hash = mix(hash, plan.energy().toughnessSpent());
        hash = mix(hash, plan.energy().stopped());
        hash = mix(hash, plan.partition().ordinal());
        return mix(hash, plan.truncated() ? 1 : 0);
    }

    private static long mix(long hash, int value) {
        return (hash ^ Integer.toUnsignedLong(value)) * 0x100000001b3L;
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

    private static Scenario rayThroughPlates(int plates) {
        return new Scenario() {
            @Override
            public Fixture build() {
                Fixture fixture = fixture(1L);
                for (int x = 0; x < plates; x++) {
                    fixture.hull.put(new BlockCell(x, 0, 0), DamageFixture.THIN);
                }
                return fixture;
            }

            @Override
            public dev.voidcraft.model.damage.DamageHit hit(Fixture fixture, long sequence) {
                return DamageFixture.ray(fixture.handle, sequence,
                        new WorldPoint(0.5, 0.5, 0.5), new WorldVector(1, 0, 0), 32);
            }
        };
    }

    /** A solid cube of side {@code 2*fill+1}, hit by a radius-{@code radius} blast. */
    private static Scenario blastIntoCube(int radius, int fill) {
        return new Scenario() {
            @Override
            public Fixture build() {
                Fixture fixture = fixture(2L);
                for (int x = -fill; x <= fill; x++) {
                    for (int y = -fill; y <= fill; y++) {
                        for (int z = -fill; z <= fill; z++) {
                            fixture.hull.put(new BlockCell(x, y, z), DamageFixture.THIN);
                        }
                    }
                }
                return fixture;
            }

            @Override
            public dev.voidcraft.model.damage.DamageHit hit(Fixture fixture, long sequence) {
                return DamageFixture.blast(
                        fixture.handle, sequence, new WorldPoint(0.5, 0.5, 0.5), 4000, radius);
            }
        };
    }

    private static Scenario cutLongBar(int length) {
        return new Scenario() {
            @Override
            public Fixture build() {
                Fixture fixture = fixture(3L);
                for (int x = 0; x < length; x++) {
                    fixture.hull.put(new BlockCell(x, 0, 0), DamageFixture.THIN);
                }
                return fixture;
            }

            @Override
            public dev.voidcraft.model.damage.DamageHit hit(Fixture fixture, long sequence) {
                return DamageFixture.ray(
                        fixture.handle, sequence, new WorldPoint((length / 2) + 0.5, 0.5, 0.5), 2);
            }
        };
    }

    private interface Scenario {
        Fixture build();

        dev.voidcraft.model.damage.DamageHit hit(Fixture fixture, long sequence);
    }

    private static Fixture fixture(long ship) {
        ShipHandle handle = new ShipHandle(new ShipKey(ship), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamagePipeline pipeline = new DamagePipeline(
                hull, DamageFixture.catalog(), config, ProtectionPolicy.ALLOW_ALL,
                new DamageWorkBudget(config), Optional.empty());
        pipeline.bindFrame(handle, 1L, DamageFixture.identityFrame());
        pipeline.beginTick(new TickStamp(1L));
        return new Fixture(handle, hull, pipeline);
    }

    private record Fixture(ShipHandle handle, DamageHull hull, DamagePipeline pipeline) {
    }

    private record Sample(
            int units,
            int dirtyCells,
            int splitVisited,
            int sampledCells,
            boolean truncated,
            long checksum) {
    }

    private record Measurement(
            String name,
            int units,
            int dirtyCells,
            int splitVisited,
            int sampledCells,
            boolean truncated,
            long checksum,
            long minNanos,
            long p50Nanos,
            long p95Nanos,
            long maxNanos,
            long p50AllocatedBytes,
            long p95AllocatedBytes) {

        @Override
        public String toString() {
            return name + " units=" + units
                    + " dirty=" + dirtyCells
                    + " splitVisited=" + splitVisited
                    + " sampled=" + sampledCells
                    + " truncated=" + truncated
                    + " checksum=" + Long.toUnsignedString(checksum, 16)
                    + " min=" + minNanos / 1000 + "us"
                    + " p50=" + p50Nanos / 1000 + "us"
                    + " p95=" + p95Nanos / 1000 + "us"
                    + " max=" + maxNanos / 1000 + "us"
                    + " allocP50=" + p50AllocatedBytes + "B"
                    + " allocP95=" + p95AllocatedBytes + "B";
        }
    }
}
