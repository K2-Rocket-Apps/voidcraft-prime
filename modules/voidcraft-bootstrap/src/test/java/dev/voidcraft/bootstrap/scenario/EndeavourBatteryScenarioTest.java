package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The battery rules on a whole ship, through the scenario harness's full tick: the Endeavour with her plant
 * wrecked, with the lock on and off, and charging from empty; then the Aeternum's real grid under AUTO with one
 * bus's plants dead and her batteries full.
 */
class EndeavourBatteryScenarioTest {

    /** The sandbox Endeavour, built and standing, with her power systems in reach. */
    private static final class Endeavour {
        final ScenarioHarness harness = new ScenarioHarness();
        final ScenarioManager manager;
        final ScenarioShip ship;
        final ShipHandle handle;
        final Map<ComponentKey, ComponentRecord> plant = new LinkedHashMap<>();

        Endeavour() {
            var stage = new FakeScenarioStage(harness.world);
            manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()), harness.systems,
                    stage);
            harness.step(null);
            manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f,
                    Optional.of(UUID.fromString("00000000-0000-0000-0000-00000000b417"))).withShip("endeavour"));
            var run = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), String.valueOf(run.failure()));
            ship = run.context().ship(SandboxScenario.ENDEAVOUR);
            harness.runUntil(manager, 200, () -> false);
            handle = ship.handle(harness.systems.directory()).orElseThrow();
            of(PowerTypes.GENERATOR).forEach(r -> plant.put(r.key(), r));
            assertEquals(4, plant.size());
        }

        List<ComponentRecord> of(ComponentTypeId type) {
            return harness.systems.registry().recordsOf(ship.key()).stream()
                    .filter(r -> r.typeId().equals(type)).toList();
        }

        void step() {
            harness.step(manager);
        }

        PowerAllocationView last() {
            return harness.systems.allocation().last(ship.key()).orElseThrow();
        }

        PowerPublishedView published() {
            return harness.systems.power().published(ship.key()).orElseThrow();
        }

        /** Sets every battery to {@code permille} of its capacity, keeping the crew's priorities. */
        void charge(int permille) {
            var allocation = harness.systems.allocation();
            allocation.flushAll();
            var priorities = allocation.snapshotDirty().stream().filter(s -> s.ship().equals(ship.key()))
                    .findFirst().map(PowerAllocationPersistState::priorities).orElse(Map.of());
            Map<PowerNodeId, Integer> stored = new HashMap<>();
            published().contributions().forEach((node, contribution) -> {
                if (contribution.role() == PowerNodeRole.STORAGE) {
                    stored.put(node, (int) ((long) contribution.declaredCapacity() * permille / 1000));
                }
            });
            assertFalse(stored.isEmpty(), "she has batteries");
            allocation.install(new PowerAllocationPersistState(ship.key(), stored, priorities));
        }

        long stored() {
            var view = published();
            return last().storedEnergy().entrySet().stream()
                    .filter(e -> view.contributions().get(e.getKey()) != null
                            && view.contributions().get(e.getKey()).role() == PowerNodeRole.STORAGE)
                    .mapToLong(Map.Entry::getValue).sum();
        }

        void wreckPlant() {
            var registry = harness.systems.registry();
            for (ComponentRecord core : plant.values()) {
                ComponentRecord live = registry.get(core.key(), ship.key()).orElseThrow();
                registry.update(live.key(), live.ship(), live.revision(), new ComponentHealth(0,
                        core.health().maximum()), ComponentOperatingState.INOPERATIVE, live.extension(),
                        ComponentCause.DAMAGE, harness.tick()).orElseThrow();
            }
        }

        int generation() {
            return last().flows().values().stream().mapToInt(PowerNetworkFlow::generation).sum();
        }

        int discharge() {
            return last().flows().values().stream().mapToInt(PowerNetworkFlow::storageDischarge).sum();
        }

        /** Twenty crew breathe in every room, so her air falls below its target and life support works. */
        void breathe() {
            var atmosphere = harness.systems.atmosphere();
            Map<dev.voidcraft.model.atmosphere.CompartmentId, Integer> crew = new HashMap<>();
            atmosphere.statuses(ship.key()).keySet().forEach(room -> crew.put(room, 20));
            assertFalse(crew.isEmpty(), "she has rooms");
            atmosphere.respire(ship.key(), crew);
        }

        /** Watt-ticks every battery holds back for life support. */
        long reserve() {
            return published().contributions().values().stream().filter(c -> c.role() == PowerNodeRole.STORAGE)
                    .mapToLong(c -> dev.voidcraft.model.power.PowerBlockRatings.lifeSupportReserve(
                            c.declaredCapacity()))
                    .sum();
        }

        /**
         * The fewest seconds any network's batteries feed its working life support units at full draw, as far as a
         * battery can discharge; a network whose plant could feed it is left out.
         */
        long secondsAtFullDraw() {
            PowerPublishedView view = published();
            var index = dev.voidcraft.model.power.PowerAllocator.index(view);
            var tuning = harness.systems.atmosphere().tuning();
            Map<dev.voidcraft.model.power.PowerNetworkId, Long> draw = new HashMap<>();
            for (ComponentRecord air : of(AtmosphereTypes.LIFE_SUPPORT)) {
                var grid = index.attached(air.placement().cell());
                if (grid != null && air.operatingState() != ComponentOperatingState.INOPERATIVE
                        && air.operatingState() != ComponentOperatingState.DESTROYED) {
                    draw.merge(grid, (long) dev.voidcraft.model.atmosphere.LifeSupportMath.wattsFor(tuning,
                            air.grade()), Long::sum);
                }
            }
            Map<dev.voidcraft.model.power.PowerNetworkId, Long> energy = new HashMap<>();
            Map<dev.voidcraft.model.power.PowerNetworkId, Long> outlet = new HashMap<>();
            view.contributions().forEach((node, c) -> {
                var grid = view.networkOf().get(node);
                if (c.role() == PowerNodeRole.STORAGE && grid != null) {
                    energy.merge(grid, (long) last().stored(node).orElse(0), Long::sum);
                    outlet.merge(grid, (long) dev.voidcraft.model.power.PowerBlockRatings.storageDischargeWatts(
                            c.declaredCapacity()), Long::sum);
                }
            });
            long least = Long.MAX_VALUE;
            for (var entry : draw.entrySet()) {
                long watts = Math.min(entry.getValue(), outlet.getOrDefault(entry.getKey(), 0L));
                int generation = last().flow(entry.getKey()).map(PowerNetworkFlow::generation).orElse(0);
                if (watts > 0 && generation == 0) {
                    least = Math.min(least, energy.getOrDefault(entry.getKey(), 0L) / (watts * 20));
                }
            }
            return least == Long.MAX_VALUE ? 0 : least;
        }

        void reserveLaunchers() {
            for (ComponentRecord launcher : of(LauncherTypes.LAUNCHER_MOUNT)) {
                harness.systems.allocation().reserveTransient(handle, launcher.key(), launcherWatts(launcher));
            }
        }
    }

    @Test
    void aWreckedPlantWithTheLockOnFeedsOnlyTheAir() {
        Endeavour e = new Endeavour();
        e.charge(1000);
        e.wreckPlant();
        for (int i = 0; i < 100; i++) {
            e.breathe();
            e.reserveLaunchers();
            e.step();
        }
        var status = e.harness.systems.allocation().lifeSupportStatus(e.ship.key());
        assertTrue(status.active(), "the lock is on: " + status);
        var view = e.last();
        assertEquals(0, e.generation(), "her plant is dead");
        assertTrue(e.stored() > 0, "her batteries still hold energy");
        for (ComponentRecord air : e.of(AtmosphereTypes.LIFE_SUPPORT)) {
            var share = view.attached().get(air.key());
            assertTrue(share != null && share.demand() > 0 && share.served() == share.demand(),
                    "air is fed from storage: " + share);
        }
        List<ComponentRecord> launchers = e.of(LauncherTypes.LAUNCHER_MOUNT);
        assertFalse(launchers.isEmpty());
        for (ComponentRecord launcher : launchers) {
            var share = view.attached().get(launcher.key());
            assertTrue(share.demand() > 0, "the launcher asks");
            assertEquals(0, share.served(), "the launcher gets nothing from storage");
        }
        List<ComponentRecord> emitters = e.of(ShieldEmitterTypes.EMITTER);
        assertEquals(6, emitters.size());
        int asking = 0;
        for (ComponentRecord emitter : emitters) {
            var share = view.attached().get(emitter.key());
            if (share != null) {
                asking += share.demand() > 0 ? 1 : 0;
                assertEquals(0, share.served(), "emitter " + emitter.placement().cell() + " gets nothing");
            }
        }
        System.out.printf("BATTERY lock on: stored=%d emitters asking=%d cause=%s seconds=%d%n", e.stored(), asking,
                status.cause(), status.secondsLeft());
        assertTrue(asking > 0, "an emitter must ask for the check to mean anything");
    }

    /**
     * With her rooms full her life support asks for nothing, yet the lock's clock is the time her batteries would
     * feed every working unit at its full draw (live run 2026-12-28: it read 0:00 with full batteries).
     */
    @Test
    void theLockOnFullAirIsTimedAtLifeSupportsFullDraw() {
        Endeavour e = new Endeavour();
        e.charge(1000);
        e.wreckPlant();
        int least = Integer.MAX_VALUE;
        for (int i = 0; i < 300; i++) {
            e.step();
            var status = e.harness.systems.allocation().lifeSupportStatus(e.ship.key());
            if (i >= 20) {
                assertTrue(status.active(), "the lock is on at step " + i + ": " + status);
                least = Math.min(least, status.secondsLeft());
            }
        }
        for (ComponentRecord air : e.of(AtmosphereTypes.LIFE_SUPPORT)) {
            var share = e.last().attached().get(air.key());
            assertTrue(share == null || share.demand() == 0, "her rooms are full, so the air asks nothing: " + share);
        }
        var status = e.harness.systems.allocation().lifeSupportStatus(e.ship.key());
        long expected = e.secondsAtFullDraw();
        System.out.printf("BATTERY full air: stored=%d seconds=%d expected=%d least=%d%n", e.stored(),
                status.secondsLeft(), expected, least);
        assertTrue(expected > 0, "she has air to feed and energy to feed it");
        assertEquals(expected, status.secondsLeft(), "the seconds her batteries feed the air at full draw");
        assertTrue(least > 0, "the clock never read 0 while her batteries were full");
    }

    /** A unit that starts asking while the lock is already on (her air going stale) is fed from the batteries. */
    @Test
    void aUnitThatStartsAskingUnderTheLockIsFedFromTheBatteries() {
        Endeavour e = new Endeavour();
        e.charge(1000);
        e.wreckPlant();
        e.harness.runUntil(e.manager, 60, () -> false);
        assertTrue(e.harness.systems.allocation().lifeSupportStatus(e.ship.key()).active(), "the lock is on");
        assertEquals(0, e.discharge(), "nothing draws on the batteries while the rooms are full");
        int asked = 0;
        for (int i = 0; i < 400 && asked == 0; i++) {
            e.breathe();
            e.step();
            var view = e.last();
            for (ComponentRecord air : e.of(AtmosphereTypes.LIFE_SUPPORT)) {
                var share = view.attached().get(air.key());
                if (share != null && share.demand() > 0) {
                    asked++;
                    assertEquals(share.demand(), share.served(), "unit " + air.placement().cell() + " is fed");
                }
            }
        }
        assertTrue(asked > 0, "her air went stale and life support asked");
        assertEquals(0, e.generation(), "her plant is dead, so it came from storage");
        assertTrue(e.discharge() > 0, "the batteries fed it");
        assertTrue(e.harness.systems.allocation().lifeSupportStatus(e.ship.key()).active(), "still locked");
    }

    @Test
    void withTheLockOffADeadPlantRunsHerForTheTimeStoredOverLoadPredicts() {
        Endeavour e = new Endeavour();
        e.charge(1000);
        e.wreckPlant();
        e.harness.runUntil(e.manager, 40, () -> false);
        assertTrue(e.harness.systems.allocation().lifeSupportStatus(e.ship.key()).active());
        assertTrue(e.harness.systems.allocation().releaseLifeSupportLock(e.handle));
        e.step();
        assertFalse(e.harness.systems.allocation().lifeSupportStatus(e.ship.key()).active(), "the order holds");
        // Each battery keeps a fifth back for life support; nothing else may draw it, and her rooms are full.
        long stored = e.stored();
        long reserve = e.reserve();
        int load = e.discharge();
        assertTrue(load > 0 && reserve > 0, "her batteries carry her load and keep a reserve");
        long predicted = (stored - reserve) / load;
        int minLoad = load;
        int maxLoad = load;
        int ticks = 0;
        while (e.stored() > reserve && ticks < predicted * 2 + 400) {
            e.step();
            ticks++;
            if (e.discharge() > 0) {
                minLoad = Math.min(minLoad, e.discharge());
                maxLoad = Math.max(maxLoad, e.discharge());
            }
        }
        System.out.printf("BATTERY lock off: stored=%d reserve=%d load=%d W (min %d max %d) predicted=%d ticks"
                + " ran=%d%n", stored, reserve, load, minLoad, maxLoad, predicted, ticks);
        assertEquals(reserve, e.stored(), "her batteries ran down to the life support reserve");
        assertEquals(reserve, e.harness.systems.allocation().lifeSupportStatus(e.ship.key()).reserve(),
                "the status names the reserve the panel shows");
        assertTrue(Math.abs(ticks - predicted) <= 20, "ran " + ticks + " ticks, predicted " + predicted + " +-20");
    }

    @Test
    void chargingFromEmptyForAThousandTicksNeverTripsABreaker() {
        Endeavour e = new Endeavour();
        e.charge(0);
        e.step();
        long start = e.stored();
        e.harness.systems.power().drainBreakerChanges();
        int trips = 0;
        int charged = 0;
        for (int i = 0; i < 1_000; i++) {
            e.step();
            trips += e.harness.systems.reactors().last(e.ship.key()).map(v -> v.queuedTripCount()).orElse(0);
            charged = Math.max(charged, e.last().flows().values().stream()
                    .mapToInt(PowerNetworkFlow::storageCharge).sum());
        }
        var changes = e.harness.systems.power().drainBreakerChanges().getOrDefault(e.ship.key(), List.of());
        System.out.printf("BATTERY charging: from %d to %d, peak charge %d W, trips %d, breaker changes %s%n", start,
                e.stored(), charged, trips, changes);
        assertTrue(start < e.stored() && charged > 0, "she charged");
        assertEquals(0, trips, "no reactor trip queued");
        assertTrue(changes.stream().noneMatch(c -> c.by() == BreakerMover.TRIPPED), "no breaker tripped");
        var breakers = e.harness.systems.power().breakerRows(e.ship.key());
        assertTrue(breakers.values().stream().allMatch(row -> row.closed()), "her breaker is still closed");
    }

    @Test
    void theAeternumUnderAutoKeepsATieClosedForADeadBusWithFullBatteries() {
        AeternumGrid grid = new AeternumGrid();
        assertTrue(grid.power.configureEmergency(grid.handle, EmergencyPowerMode.AUTO));
        grid.fillBatteries();
        AeternumFrame.Bus dead = AeternumFrame.Bus.values()[0];
        grid.killPlantsOf(dead);
        Set<PowerNodeId> closedByAuto = new HashSet<>();
        int ticks = 0;
        for (; ticks < 3_000 && closedByAuto.isEmpty(); ticks++) {
            grid.tick();
            closedByAuto.addAll(grid.autoClosedTies());
        }
        assertFalse(closedByAuto.isEmpty(), "Auto closes a tie to feed bus " + dead + " within " + ticks + " ticks");
        long lowest = Long.MAX_VALUE;
        for (int i = 0; i < 2_000; i++) {
            grid.tick();
            for (PowerNodeId tie : closedByAuto) {
                assertTrue(grid.autoClosedTies().contains(tie), "tie " + tie + " reopened after " + i + " ticks");
            }
            lowest = Math.min(lowest, grid.batteryPermille());
        }
        System.out.printf("AETERNUM auto: %d ties closed for bus %s after %d ticks, batteries never below %d/1000%n",
                closedByAuto.size(), dead, ticks, lowest);
        assertTrue(lowest >= 950, "her batteries stayed full: " + lowest + "/1000");
    }

    /** The Aeternum's components in the production power system and allocator, with her cross-ties built open. */
    private static final class AeternumGrid {
        static final ShipKey SHIP = new ShipKey(4402);
        final ShipworksBuild build = AeternumHull.build().hull();
        final BlueprintPowerGrid grid = new BlueprintPowerGrid(SHIP, build.ship, AeternumGrid::open);
        final PowerNetworkSystem power = grid.power;
        final PowerAllocationSystem allocation = grid.allocation;
        final ShipHandle handle = grid.handle;

        AeternumGrid() {
            grid.settle();
        }

        /** A cross-tie built open, so Auto may close it; the crew never touched it. */
        private static Optional<ComponentExtension> open(ComponentTypeId type, Optional<ComponentExtension> ext) {
            if (!type.equals(PowerTypes.BREAKER)) {
                return ext;
            }
            return ext.map(e -> e instanceof PowerLinkExtension link
                    ? new PowerLinkExtension(link.typeId(), link.declaredCapacity(), link.linkCapacity(), false)
                    : e);
        }

        void fillBatteries() {
            Map<PowerNodeId, Integer> full = new HashMap<>();
            grid.settle().contributions().forEach((node, contribution) -> {
                if (contribution.role() == PowerNodeRole.STORAGE) {
                    full.put(node, contribution.declaredCapacity());
                }
            });
            assertFalse(full.isEmpty());
            allocation.install(new PowerAllocationPersistState(SHIP, full, Map.of()));
        }

        void killPlantsOf(AeternumFrame.Bus bus) {
            int killed = 0;
            for (var plant : build.plants.values()) {
                for (BlockCell cell : plant) {
                    if (AeternumPowerGrid.owner(cell) == bus) {
                        grid.damage(cell, true);
                        killed++;
                    }
                }
            }
            assertTrue(killed > 0, "bus " + bus + " has plants");
        }

        /** One P4 to P8 power tick: topology, every load asking, the solve, and the emergency commit. */
        void tick() {
            power.pumpTopology();
            TickStamp now = grid.stamp();
            for (ComponentRecord r : grid.records.values()) {
                int watts = BlueprintPowerGrid.demand(r);
                if (watts > 0) {
                    allocation.reserveTransient(handle, r.key(), watts);
                }
            }
            allocation.solve(handle, now).orElseThrow();
            power.emergency().commit(handle, now);
        }

        Set<PowerNodeId> autoClosedTies() {
            Set<PowerNodeId> closed = new HashSet<>();
            power.breakerRows(SHIP).forEach((key, row) -> {
                PowerNodeId node = PowerNodeId.ofComponent(key);
                if (row.closed() && power.emergency().autoClosed(SHIP, node)) {
                    closed.add(node);
                }
            });
            return closed;
        }

        long batteryPermille() {
            var view = power.published(SHIP).orElseThrow();
            long stored = 0;
            long capacity = 0;
            for (var entry : allocation.last(SHIP).orElseThrow().storedEnergy().entrySet()) {
                var node = view.contributions().get(entry.getKey());
                if (node != null && node.role() == PowerNodeRole.STORAGE) {
                    stored += entry.getValue();
                    capacity += node.declaredCapacity();
                }
            }
            return capacity == 0 ? 0 : stored * 1000 / capacity;
        }
    }

    private static int launcherWatts(ComponentRecord launcher) {
        MunitionKind kind = LauncherTuning.chambers(MunitionKind.TORPEDO, launcher.grade()) ? MunitionKind.TORPEDO
                : MunitionKind.MISSILE;
        return LauncherTuning.forKind(kind, launcher.grade()).launchPowerWatts();
    }
}
