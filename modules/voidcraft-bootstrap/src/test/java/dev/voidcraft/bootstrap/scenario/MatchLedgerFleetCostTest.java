package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.alert.HookFanout;
import dev.voidcraft.domain.combat.ShipCombatStatusListener;
import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.domain.match.MatchLedger;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.repair.RepairCommitObserver;
import dev.voidcraft.domain.station.StationLeaseListener;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Observes only Issue #319's ledger callbacks during the existing Endeavour-versus-eight fleet fixture. */
class MatchLedgerFleetCostTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000319");
    private static final int WARMUP_TICKS = 200;
    private static final int MEASURED_TICKS = 400;

    @Test
    void measuresProductionMatchLedgerCallbacksInNineShipFleet() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        MatchLedger ledger = new MatchLedger((ship, mount) -> harness.registry.get(mount, ship).value()
                .flatMap(dev.voidcraft.model.component.ComponentRecord::extension)
                .filter(dev.voidcraft.model.weapon.WeaponExtension.class::isInstance)
                .map(extension -> ((dev.voidcraft.model.weapon.WeaponExtension) extension).kind()
                        == dev.voidcraft.model.weapon.WeaponKind.SPINAL
                                ? MatchResults.Family.SPINAL : MatchResults.Family.BEAM)
                .orElse(MatchResults.Family.OTHER), key -> harness.projectileRegistry.get(key).value());
        TimedCallbacks callbacks = new TimedCallbacks(ledger);
        boolean managerStarted = false;
        try {
            harness.step(null);
            manager.start("fleet", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                    OptionalInt.of(8)));
            managerStarted = true;
            ScenarioRun run = manager.active().orElseThrow();
            harness.runUntil(manager, 12_000,
                    () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure());
            ScenarioContext context = run.context();
            assertEquals(9, context.ships().size(), "the real fleet fixture is one Endeavour and eight corvettes");

            ledger.begin(UUID.fromString("31900000-0000-0000-0000-000000000001"), List.of(), harness.tick().tick());
            // begin clears the watch set, so install the exact nine ship rows after it.
            callbacks.watchFleet(context);
            harness.damage.addOutcomeObserver(callbacks);
            harness.weapons.addShotObserver(callbacks);
            harness.launchers.addEffectHook(HookFanout.projectiles(harness.alertFeed, callbacks));
            harness.repairs.addCommitObserver(callbacks);
            harness.stationProtocol.addLeaseListener(callbacks);
            harness.combatStatus.addListener(callbacks);

            ledger.live(harness.tick().tick());
            callbacks.live();
            callbacks.restoreCurrentLeases(context, harness);
            manager.startStaged("fleet");
            harness.runUntil(manager, WARMUP_TICKS, () -> false);
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.outcome());

            long[] costs = new long[MEASURED_TICKS];
            long[] allocations = new long[MEASURED_TICKS];
            callbacks.measure(true);
            for (int tick = 0; tick < MEASURED_TICKS; tick++) {
                callbacks.startTick();
                harness.step(manager);
                costs[tick] = callbacks.finishTick();
                allocations[tick] = callbacks.finishAllocationTick();
            }
            callbacks.measure(false);

            assertEquals(9, harness.world.directory().activeShips().size());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), "the measured observer leaves the match running");
            assertTrue(callbacks.measuredCommittedHits() > 0,
                    "the production damage pipeline committed hits during measured ticks: " + callbacks.events());
            assertTrue(callbacks.totalTimedCallbacks() > 0, "timed ledger callback count is nonzero");
            assertTrue(ledger.actorCount() <= MatchResults.MAX_ACTORS);
            assertFalse(ledger.problem().isPresent(), () -> ledger.problem().orElse(""));

            String record = costJson(costs, allocations, callbacks);
            System.out.println("COST_JSON " + record);

            ledger.clear();
            assertEquals(0, ledger.actorCount(), "clear releases actor histories");
            ledger.begin(UUID.fromString("31900000-0000-0000-0000-000000000002"), List.of(), harness.tick().tick());
            MatchResults empty = ledger.snapshot("cost-fixture", "ABORTED", "measurement-ended", -1,
                    harness.tick().tick(), new MatchResults.Timings(0, 0, 0),
                    new MatchResults.TickStats(0, 0, 0, 0, 0));
            assertTrue(empty.ships().isEmpty(), "clear releases watched ship rows");
            assertTrue(empty.actors().isEmpty(), "clear releases actor rows");
            assertTrue(ledger.problem().isEmpty(), "clear releases overflow state");
        } finally {
            if (managerStarted && manager.active().isPresent()) {
                manager.stop("fleet");
            }
            ledger.clear();
        }
    }

    private static String costJson(long[] costs, long[] allocations, TimedCallbacks callbacks) {
        long[] sorted = costs.clone();
        Arrays.sort(sorted);
        long[] allocated = allocations.clone();
        Arrays.sort(allocated);
        Runtime runtime = Runtime.getRuntime();
        return "{\"fixture\":\"Endeavour-vs-8-corvettes\",\"warmupTicks\":" + WARMUP_TICKS
                + ",\"measuredTicks\":" + MEASURED_TICKS + ",\"jvm\":" + quote(System.getProperty("java.version"))
                + ",\"vm\":" + quote(System.getProperty("java.vm.name")) + ",\"os\":"
                + quote(System.getProperty("os.name")) + ",\"osVersion\":" + quote(System.getProperty("os.version"))
                + ",\"architecture\":" + quote(System.getProperty("os.arch"))
                + ",\"availableProcessors\":" + runtime.availableProcessors() + ",\"maxHeapBytes\":"
                + runtime.maxMemory() + ",\"callbackCostNanosPerTick\":{\"p50\":" + percentile(sorted, 0.50)
                + ",\"p95\":" + percentile(sorted, 0.95) + ",\"p99\":" + percentile(sorted, 0.99)
                + ",\"max\":" + sorted[sorted.length - 1] + "},\"allocationBytesPerTick\":"
                + (allocations[0] < 0 ? "null" : "{\"p50\":" + percentile(allocated, 0.50) + ",\"p95\":"
                        + percentile(allocated, 0.95) + ",\"p99\":" + percentile(allocated, 0.99) + ",\"max\":"
                        + allocated[allocated.length - 1] + "}") + ",\"allocationMeasurement\":"
                + quote(callbacks.allocationAvailable() ? "ThreadMXBean around each ledger delegate callback"
                        : "unavailable on this JVM") + ",\"timedCallbacks\":" + callbacks.totalTimedCallbacks()
                + ",\"liveEventCounts\":" + callbacks.eventsJson() + ",\"measuredEventCounts\":"
                + callbacks.measuredEventsJson() + ",\"damageHitsCommitted\":" + callbacks.committedHits()
                + ",\"measuredDamageHitsCommitted\":" + callbacks.measuredCommittedHits()
                + ",\"measurement\":"
                + quote("sum of MatchLedger delegate callback wall time in each harness simulation tick") + "}";
    }

    private static long percentile(long[] sorted, double quantile) {
        int index = Math.max(0, (int) Math.ceil(sorted.length * quantile) - 1);
        return sorted[index];
    }

    private static String quote(String text) {
        StringBuilder result = new StringBuilder("\"");
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            switch (character) {
                case '"' -> result.append("\\\"");
                case '\\' -> result.append("\\\\");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> result.append(Character.isISOControl(character) ? ' ' : character);
            }
        }
        return result.append('"').toString();
    }

    private static final class TimedCallbacks implements DamageOutcomeObserver, WeaponShotObserver,
            ProjectileEffectHook, StationLeaseListener, ShipCombatStatusListener, RepairCommitObserver {
        private static final int DAMAGE = 0;
        private static final int SHOT = 1;
        private static final int LAUNCH = 2;
        private static final int REPAIR = 3;
        private static final int LEASE_GRANT = 4;
        private static final int LEASE_END = 5;
        private static final int STATUS = 6;

        private final MatchLedger ledger;
        private final long[] eventCounts = new long[7];
        private final long[] timedEventCounts = new long[7];
        private final ThreadMXBean allocationBean;
        private final long threadId = Thread.currentThread().getId();
        private boolean live;
        private boolean measuring;
        private long tickNanos;
        private long tickAllocations;
        private long measuredCallbacks;
        private long committedHits;
        private long measuredCommittedHits;

        private TimedCallbacks(MatchLedger ledger) {
            this.ledger = ledger;
            ThreadMXBean found = ManagementFactory.getThreadMXBean() instanceof ThreadMXBean bean
                    && bean.isThreadAllocatedMemorySupported() ? bean : null;
            if (found != null) {
                try {
                    if (!found.isThreadAllocatedMemoryEnabled()) {
                        found.setThreadAllocatedMemoryEnabled(true);
                    }
                } catch (RuntimeException unavailable) {
                    found = null;
                }
            }
            allocationBean = found;
        }

        void watchFleet(ScenarioContext context) {
            ledger.watchShip(context.ship(FleetScenario.ENDEAVOUR).key(), "Endeavour", 0);
            for (int index = 0; index < 8; index++) {
                var ship = context.ship(FleetScenario.name(index));
                ledger.watchShip(ship.key(), ship.name(), 1);
            }
        }

        void restoreCurrentLeases(ScenarioContext context, ScenarioHarness harness) {
            for (var ship : context.ships()) {
                var handle = ship.handle(context.systems().directory()).orElseThrow();
                for (var session : harness.stationProtocol.sessionsOf(ship.key())) {
                    for (var lease : harness.stationProtocol.leasesAt(session.station())) {
                        ledger.onLeaseGranted(lease, handle, harness.tick());
                    }
                }
            }
        }

        void live() {
            live = true;
        }

        void measure(boolean enabled) {
            measuring = enabled;
        }

        void startTick() {
            tickNanos = 0;
            tickAllocations = allocationBean == null ? -1 : 0;
        }

        long finishTick() {
            return tickNanos;
        }

        long finishAllocationTick() {
            return tickAllocations;
        }

        long totalTimedCallbacks() {
            return measuredCallbacks;
        }

        long committedHits() {
            return committedHits;
        }

        long measuredCommittedHits() {
            return measuredCommittedHits;
        }

        boolean allocationAvailable() {
            return allocationBean != null;
        }

        String events() {
            return eventsJson();
        }

        String eventsJson() {
            return "{\"damageOutcomes\":" + eventCounts[DAMAGE] + ",\"shotsResolved\":" + eventCounts[SHOT]
                    + ",\"launches\":" + eventCounts[LAUNCH] + ",\"repairs\":" + eventCounts[REPAIR]
                    + ",\"leaseGrants\":" + eventCounts[LEASE_GRANT] + ",\"leaseEnds\":"
                    + eventCounts[LEASE_END] + ",\"combatStatusChanges\":" + eventCounts[STATUS] + "}";
        }

        String measuredEventsJson() {
            return "{\"damageOutcomes\":" + timedEventCounts[DAMAGE] + ",\"shotsResolved\":"
                    + timedEventCounts[SHOT] + ",\"launches\":" + timedEventCounts[LAUNCH] + ",\"repairs\":"
                    + timedEventCounts[REPAIR] + ",\"leaseGrants\":" + timedEventCounts[LEASE_GRANT]
                    + ",\"leaseEnds\":" + timedEventCounts[LEASE_END] + ",\"combatStatusChanges\":"
                    + timedEventCounts[STATUS] + "}";
        }

        @Override
        public void onDamageOutcome(DamageOutcome outcome) {
            if (live) {
                eventCounts[DAMAGE]++;
                if (outcome.committed() && damageEnergy(outcome) > 0) {
                    committedHits++;
                    if (measuring) {
                        measuredCommittedHits++;
                    }
                }
            }
            time(DAMAGE, () -> ledger.onDamageOutcome(outcome));
        }

        @Override
        public void onShotResolved(Shot shot) {
            if (live) {
                eventCounts[SHOT]++;
            }
            time(SHOT, () -> ledger.onShotResolved(shot));
        }

        @Override
        public void onLaunch(ProjectileLaunchEvent event) {
            if (live) {
                eventCounts[LAUNCH]++;
            }
            time(LAUNCH, () -> ledger.onLaunch(event));
        }

        @Override
        public void onRepairCommitted(dev.voidcraft.model.repair.RepairActionKey actor,
                dev.voidcraft.model.repair.RepairTask task, TickStamp tick) {
            if (live) {
                eventCounts[REPAIR]++;
            }
            time(REPAIR, () -> ledger.repaired(actor, task, tick));
        }

        @Override
        public void onLeaseGranted(dev.voidcraft.model.station.ControlLease lease,
                dev.voidcraft.model.ship.ShipHandle ship, TickStamp tick) {
            if (live) {
                eventCounts[LEASE_GRANT]++;
            }
            time(LEASE_GRANT, () -> ledger.onLeaseGranted(lease, ship, tick));
        }

        @Override
        public void onLeaseEnded(dev.voidcraft.model.station.ControlLease lease,
                dev.voidcraft.model.station.LeaseEndReason reason, dev.voidcraft.model.ship.ShipHandle ship,
                TickStamp tick) {
            if (live) {
                eventCounts[LEASE_END]++;
            }
            time(LEASE_END, () -> ledger.onLeaseEnded(lease, reason, ship, tick));
        }

        @Override
        public void onCombatStatusChanged(dev.voidcraft.model.combat.ShipCombatStatusChange change) {
            if (live) {
                eventCounts[STATUS]++;
            }
            time(STATUS, () -> ledger.onCombatStatusChanged(change));
        }

        private void time(int kind, Runnable callback) {
            if (!measuring) {
                callback.run();
                return;
            }
            long allocatedBefore = allocationBean == null ? -1 : allocationBean.getThreadAllocatedBytes(threadId);
            long started = System.nanoTime();
            try {
                callback.run();
            } finally {
                tickNanos += System.nanoTime() - started;
                timedEventCounts[kind]++;
                measuredCallbacks++;
                if (allocationBean != null) {
                    tickAllocations += Math.max(0, allocationBean.getThreadAllocatedBytes(threadId) - allocatedBefore);
                }
            }
        }

        private static long damageEnergy(DamageOutcome outcome) {
            var energy = outcome.plan().orElseThrow().energy();
            return (long) energy.shieldAbsorbed() + energy.armorSpent() + energy.toughnessSpent();
        }
    }
}
