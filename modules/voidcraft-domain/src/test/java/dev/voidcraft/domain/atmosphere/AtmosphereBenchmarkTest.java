package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0034 D5's scale claims, asserted as work rather than as wall-clock.
 *
 * <p>No absolute millisecond budget is claimed here and none could be: ADR-0003 registers no
 * {@code ref-server}, so this host may compare a run against itself and against a bound on work,
 * and nothing else. What is asserted instead is the property the budgets actually depend on —
 * that per-tick work follows the <em>active</em> connection set and not the ship — because a
 * subsystem proportional to compartment count fails every tier at once, and one proportional to
 * change fails none of them for the same reason.
 *
 * <p>ADR-0003's compartment counts are 120 at tier S, 720 at tier L, and 1,920 at tier M. The
 * fixtures below run at and above the largest of those.
 */
class AtmosphereBenchmarkTest {

    private static final ShipKey SHIP = new ShipKey(2_900L);
    private static final AtmosphereTuning TUNING = AtmosphereTuning.defaults();

    @Test
    @DisplayName("an equilibrated mega-tier ship costs no active connections and no payload")
    void settledShipsCostNothing() {
        Rig rig = new Rig(1_920);
        rig.settle(4_000);

        AtmosphereShipView view = rig.solve();

        assertEquals(0, view.activeConnections(),
                "a sealed, equalized ship has nothing awake");
        assertEquals(0, view.activeCompartments());
        assertTrue(view.quiet(), "and produces no payload for any observer");
        System.out.println("issue-29 settled-mega compartments=" + rig.compartments
                + " activeConnections=" + view.activeConnections()
                + " activeCompartments=" + view.activeCompartments());
    }

    @Test
    @DisplayName("per-tick work follows the active set, not the compartment count")
    void workFollowsTheActiveSetNotTheShip() {
        long small = activeCompartmentsAfterOneBreach(240);
        long mega = activeCompartmentsAfterOneBreach(1_920);

        System.out.println("issue-29 one-breach-active small=" + small + " mega=" + mega);
        assertEquals(small, mega,
                "one breach wakes the same neighbourhood on a ship eight times the size");
        assertTrue(mega <= 4, "and that neighbourhood is small, got " + mega);
    }

    @Test
    @DisplayName("a settled mega ship costs bounded time per tick, measured against itself")
    void settledTicksAreCheap() {
        Rig rig = new Rig(1_920);
        rig.settle(4_000);
        for (int warm = 0; warm < 2_000; warm++) {
            rig.solve();
        }

        long start = System.nanoTime();
        int ticks = 10_000;
        for (int i = 0; i < ticks; i++) {
            rig.solve();
        }
        long perTick = (System.nanoTime() - start) / ticks;

        System.out.println("issue-29 settled-tick-ns compartments=" + rig.compartments
                + " nsPerTick=" + perTick);
        // Not an ADR-0003 budget claim: it is a guard against the class of regression where a
        // settled ship starts walking its own compartment map again. A per-tick cost that stayed
        // proportional to 1,920 rooms would not fit in a millisecond on any host this runs on.
        assertTrue(perTick < 1_000_000L,
                "a settled mega ship should not cost a millisecond a tick, got " + perTick + " ns");
    }

    @Test
    @DisplayName("a long venting run conserves to within a millionth of a mole")
    void longRunsDoNotDrift() {
        Rig rig = new Rig(64);
        rig.settle(2_000);
        double before = rig.totalMoles();
        rig.breach();

        double vented = 0.0;
        for (int i = 0; i < 100_000; i++) {
            vented += rig.solve().vacuumLossMoles();
        }

        double after = rig.totalMoles();
        double drift = Math.abs(before - (after + vented));
        System.out.println("issue-29 drift-100k-ticks before=" + before + " after=" + after
                + " vented=" + vented + " drift=" + drift);
        assertTrue(drift < 1.0e-6,
                "a hundred thousand ticks of venting drifted " + drift + " mol");
    }

    @Test
    @DisplayName("a settled tick allocates nothing that scales with the ship")
    void settledTicksDoNotAllocatePerCompartment() {
        Rig small = new Rig(240);
        Rig mega = new Rig(1_920);
        small.settle(4_000);
        mega.settle(4_000);
        for (int warm = 0; warm < 500; warm++) {
            small.solve();
            mega.solve();
        }

        long smallBytes = allocatedPerTick(small);
        long megaBytes = allocatedPerTick(mega);

        System.out.println("issue-29 settled-alloc-bytes small=" + smallBytes
                + " mega=" + megaBytes);
        // An unmeasurable JVM skips rather than passes. A benchmark that quietly compares zero to
        // zero is the "empty or tautological test" Issue #4 ruled out as a gate.
        org.junit.jupiter.api.Assumptions.assumeTrue(
                smallBytes > 0 && megaBytes > 0,
                "this JVM does not expose per-thread allocation counters");
        // Eight times the rooms must not mean eight times the garbage. The bound is generous
        // because the measurement includes the thread's own bookkeeping; what it rules out is the
        // shape where a settled tick rebuilds a map of the ship.
        assertTrue(megaBytes < smallBytes + 4_096,
                "settled allocation grew with ship size: small=" + smallBytes
                        + " mega=" + megaBytes);
    }

    /**
     * Heap bytes allocated per settled tick, measured over a window in which no collection ran.
     *
     * <p>Deliberately <em>not</em> {@code com.sun.management.ThreadMXBean.getThreadAllocatedBytes},
     * which is the natural instrument and is the one ADR-0032's benchmark reaches for: ADR-0002's
     * boundary rules approve no {@code com.sun} reference, and the architecture gate rejects it
     * from a string literal as firmly as from an import — correctly, because a gate a test can
     * evade by concatenating a package name is not a gate.
     *
     * <p>So this uses the platform heap counter and discards any window a garbage collection
     * touched, which is what makes a delta from a shared heap mean anything at all. A run where
     * every window is disturbed returns a negative value and the caller skips rather than asserting
     * on noise.
     *
     * @param rig the ship to tick
     * @return bytes per tick, or a negative value when no clean window was available
     */
    private static long allocatedPerTick(Rig rig) {
        int ticks = 2_000;
        for (int attempt = 0; attempt < 8; attempt++) {
            long collectionsBefore = collectionCount();
            long before = heapUsedBytes();
            for (int i = 0; i < ticks; i++) {
                rig.solve();
            }
            long after = heapUsedBytes();
            if (collectionCount() == collectionsBefore && after >= before) {
                return (after - before) / ticks;
            }
        }
        return -1L;
    }

    private static long heapUsedBytes() {
        return java.lang.management.ManagementFactory.getMemoryMXBean()
                .getHeapMemoryUsage()
                .getUsed();
    }

    private static long collectionCount() {
        long total = 0L;
        for (java.lang.management.GarbageCollectorMXBean collector
                : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            long count = collector.getCollectionCount();
            if (count > 0L) {
                total += count;
            }
        }
        return total;
    }

    private static long activeCompartmentsAfterOneBreach(int compartments) {
        Rig rig = new Rig(compartments);
        rig.settle(4_000);
        assertEquals(0, rig.solve().activeConnections(), "the rig has to settle first");
        rig.breach();
        return rig.solve().activeCompartments();
    }

    /**
     * A chain of sealed rooms: every pair joined by a closed door, so nothing conducts until the
     * fixture opens something. That is the shape a real ship spends most of its life in.
     */
    private static final class Rig {

        private final int compartments;
        private final AtmosphereTopologyStub topology = new AtmosphereTopologyStub();
        private final CompartmentAtmosphereSystem atmosphere;
        private final ShipHandle handle;
        private long tick = 1L;
        private long version = 1L;

        private Rig(int compartments) {
            this.compartments = compartments;
            ComponentRegistry registry = new ComponentRegistry(new ComponentTypeCatalog());
            PowerNetworkSystem powerTopology = new PowerNetworkSystem(
                    registry,
                    new PowerTopologyScheduler(
                            PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            atmosphere = new CompartmentAtmosphereSystem(
                    topology,
                    registry,
                    new PowerAllocationSystem(registry, powerTopology, Optional.empty()),
                    TUNING,
                    Optional.empty());
            handle = new ShipHandle(SHIP, ShipEpoch.INITIAL.next());
            atmosphere.onLifecycleTransition(new ShipLifecycleTransition(
                    new ShipHandle(SHIP, ShipEpoch.INITIAL),
                    handle,
                    ShipLifecycleState.DISCOVERED,
                    ShipLifecycleState.ACTIVE,
                    LifecycleReason.INDEX_BUILD_PUBLISHED,
                    new TickStamp(tick)));
            publish(false);
        }

        /** Publish the chain; {@code breached} adds a vacuum aperture to the first room only. */
        private void publish(boolean breached) {
            AtmosphereTopologyStub.Builder builder =
                    new AtmosphereTopologyStub.Builder(SHIP, version++);
            for (int i = 1; i <= compartments; i++) {
                CompartmentId id = new CompartmentId(i);
                BlockCell anchor = new BlockCell(i * 4, 0, 0);
                if (breached && i == 1) {
                    builder.breachedRoom(id, 24, anchor, anchor.offset(1, 0, 0));
                } else {
                    builder.room(id, 24, anchor, anchor.offset(1, 0, 0));
                }
            }
            for (int i = 1; i < compartments; i++) {
                builder.link(
                        ConnectionKind.DOOR, false, 4,
                        new CompartmentId(i), new CompartmentId(i + 1));
            }
            if (breached) {
                builder.vent(ConnectionKind.BREACH, 3, new CompartmentId(1));
            }
            topology.publish(SHIP, builder.build());
        }

        private void breach() {
            publish(true);
        }

        private AtmosphereShipView solve() {
            TickStamp stamp = new TickStamp(++tick);
            atmosphere.declareDemand(handle, stamp);
            return atmosphere.solve(handle, stamp).orElseThrow();
        }

        private void settle(int ticks) {
            for (int i = 0; i < ticks; i++) {
                solve();
            }
        }

        private double totalMoles() {
            double total = 0.0;
            for (CompartmentId id : atmosphere.statuses(SHIP).keySet()) {
                total += atmosphere.gas(SHIP, id).orElseThrow().totalMoles();
            }
            return total;
        }
    }
}
