package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.warp.WarpDriveCoreTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.WarpDriveRatings;
import dev.voidcraft.model.warp.WarpScannerClasses;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0185 and the logic plan's section 5: every Endeavour and Resolution carries both drive cores, the warp scanner's
 * allowance and a charging warp drive on top of every gun's burst draw at once, in the mod's own power code (the
 * allocator and its network ratings), not only by the declared numbers.
 */
class WarpPowerBudgetTest {

    /**
     * Every gun bursting and every coil charging, then the same again with both cores on top, her warp scanner
     * drawing its class's figure throughout. The cores must take nothing any other load was served without them, and
     * a ship whose plant carries the rest must carry it all, the cores and the scanner in full. A ship whose plant
     * cannot carry her guns and coils even without the cores may shed a core only as its coils already were, by
     * priority. No hull is that short now: Endeavour 2's was
     * until her deck trunk was graded ({@link #endeavourTwoBurstsEveryGunWhileHerCoilsAndCoresCharge}).
     */
    @ParameterizedTest
    @ValueSource(strings = {"endeavour", "endeavour2", "endeavour3", "endeavour4", "endeavour5", "resolution",
            "resolution2", "resolution3", "resolution4", "resolution5"})
    void everyShipCarriesCoresScannerAndWarpAtOnce(String id) {
        var before = solve(id, false);
        var after = solve(id, true);
        long cores = after.rig.records().stream().filter(record -> WarpDriveCoreTypes.kindOf(record).isPresent())
                .count();
        assertEquals(2, cores, id + " carries both cores");
        var scanners = after.rig.records().stream().filter(WarpScannerTypes::isScanner).toList();
        assertEquals(1, scanners.size(), id + " carries one warp scanner");
        for (var scanner : scanners) {
            var share = after.view.attached().get(scanner.key());
            assertTrue(share != null, id + ": her scanner is on a network");
            assertEquals(WarpScannerClasses.drawWatts(scanner.grade()), share.demand(), id + " scanner draw");
            assertEquals(share.demand(), share.served(), id + ": her scanner is served in full " + share);
        }
        assertEquals(PowerDegradeReason.NONE, after.view.degrade(), id);
        after.demands.forEach((key, watts) -> {
            var share = after.view.attached().get(key);
            assertTrue(share != null && share.demand() >= watts, id + ": the draw of " + after.named(key)
                    + " must reach the allocation, was " + share);
        });
        boolean coilsShortBefore = before.rig.records().stream().filter(WarpCoilTypes::isCoil)
                .anyMatch(coil -> before.view.attached().get(coil.key()).served()
                        < before.view.attached().get(coil.key()).demand());
        for (var record : after.rig.records()) {
            if (WarpDriveCoreTypes.kindOf(record).isPresent()) {
                var share = after.view.attached().get(record.key());
                if (before.allServed()) {
                    assertEquals(share.demand(), share.served(), id + " " + after.named(record.key()) + " " + share);
                } else if (share.served() < share.demand()) {
                    // Her plant was short before the cores came: a core may go only as its coils already went, by
                    // priority on a short network, never as a core no network reaches.
                    assertEquals(PowerShedReason.PRIORITY, share.reason(), id + " " + after.named(record.key()));
                    assertTrue(coilsShortBefore, id + ": a core shed while every coil was fed without the cores");
                }
            }
        }
        var servedBefore = before.servedByCell();
        var servedAfter = after.servedByCell();
        servedBefore.forEach((cell, watts) -> assertEquals(watts, servedAfter.get(cell),
                id + ": the cores took watts from the load at " + cell));
        if (before.allServed()) {
            after.demands.keySet().forEach(key -> {
                var share = after.view.attached().get(key);
                assertEquals(share.demand(), share.served(), id + " " + after.named(key) + " " + share);
            });
        }
        // No network over its conduit and breaker rating that was not over it without the cores.
        var overBefore = before.overRated();
        var overAfter = after.overRated();
        assertTrue(overBefore.keySet().containsAll(overAfter.keySet()), id + ": over rating with the cores " + overAfter
                + ", without them " + overBefore);
        if (before.allServed()) {
            assertTrue(overAfter.isEmpty(), id + " networks over rating " + overAfter);
        }
        var published = after.rig.harness.systems.power().published(after.rig.ship.key()).orElseThrow();
        System.out.printf("%s plant=%d W; guns and coils %d of %d W served, over rating %s; with cores and scanner"
                + " %d of %d W, over rating %s%n", id,
                published.aggregates().values().stream().mapToInt(a -> a.generationCapacity()).sum(),
                before.served(), before.demanded(), overBefore, after.served(), after.demanded(), overAfter);
    }

    /**
     * The drive as it is flown: her guns quiet, every coil charging, both cores and her warp scanner, on every
     * Endeavour and Resolution. Every one of those loads is served in full.
     */
    @ParameterizedTest
    @ValueSource(strings = {"endeavour", "endeavour2", "endeavour3", "endeavour4", "endeavour5", "resolution",
            "resolution2", "resolution3", "resolution4", "resolution5"})
    void everyShipChargesWarpWithBothCoresWhileHerGunsAreQuiet(String id) {
        var rig = spawn(id);
        var demands = demands(rig, false, true);
        hold(rig, demands, 100);
        var solve = new Solve(rig, demands, rig.harness.systems.allocation().last(rig.ship.key()).orElseThrow());
        assertEquals(PowerDegradeReason.NONE, solve.view.degrade(), id);
        demands.forEach((key, watts) -> {
            var share = solve.view.attached().get(key);
            assertTrue(share != null && share.demand() >= watts && share.served() == share.demand(),
                    id + " " + solve.named(key) + " " + share);
        });
    }

    /**
     * Endeavour 2's follow-up from ADR-0185: refitted to capital throughout, she bursts every capital gun while her
     * capital coils charge and both cores and the scanner draw, every load served in full and no network over its
     * conduit and breaker rating (an overloaded network stresses its breaker until it trips).
     */
    @Test
    void endeavourTwoBurstsEveryGunWhileHerCoilsAndCoresCharge() {
        var after = solve("endeavour2", true);
        var published = after.rig.harness.systems.power().published(after.rig.ship.key()).orElseThrow();
        String plant = "flows " + after.view.flows().values() + ", networks " + published.aggregates().values();
        after.demands.forEach((key, watts) -> {
            var share = after.view.attached().get(key);
            assertTrue(share != null && share.served() == share.demand() && share.demand() >= watts,
                    after.named(key) + " " + share + "; " + plant);
        });
        assertTrue(after.overRated().isEmpty(), "over rating " + after.overRated() + "; " + plant);
    }

    /** One solve: every gun's burst and every coil, and with {@code cores} both cores and the scanner's draw. */
    private static Solve solve(String id, boolean cores) {
        var rig = spawn(id);
        var demands = demands(rig, true, cores);
        hold(rig, demands, 100);
        return new Solve(rig, demands, rig.harness.systems.allocation().last(rig.ship.key()).orElseThrow());
    }

    private record Solve(Rig rig, Map<ComponentKey, Integer> demands, PowerAllocationView view) {
        String named(ComponentKey key) {
            return rig.records().stream().filter(record -> record.key().equals(key)).findFirst()
                    .map(record -> record.typeId() + "/" + record.grade() + " at " + record.placement().cell())
                    .orElse(String.valueOf(key));
        }

        /** What each load other than a core was served, by where it stands (keys need not match across spawns). */
        Map<BlockCell, Integer> servedByCell() {
            var served = new HashMap<BlockCell, Integer>();
            for (var record : rig.records()) {
                var share = view.attached().get(record.key());
                if (share != null && demands.containsKey(record.key())
                        && WarpDriveCoreTypes.kindOf(record).isEmpty()) {
                    served.put(record.placement().cell(), share.served());
                }
            }
            return served;
        }

        /** The networks whose consumption and storage charge exceed their conduit and breaker rating. */
        java.util.SortedMap<String, String> overRated() {
            var published = rig.harness.systems.power().published(rig.ship.key()).orElseThrow();
            var over = new java.util.TreeMap<String, String>();
            for (var flow : view.flows().values()) {
                var aggregate = published.aggregates().get(flow.network());
                int rating = OverloadMath.networkRating(aggregate, ReactorTuning.defaults());
                if (OverloadMath.overloadEvaluated(aggregate.conduitCount(), aggregate.breakerCount())
                        && flow.consumption() + flow.storageCharge() > rating) {
                    int load = flow.consumption() + flow.storageCharge();
                    over.put(String.valueOf(flow.network()), load + "/" + rating);
                }
            }
            return over;
        }

        boolean allServed() {
            return demands.keySet().stream().allMatch(key -> {
                var share = view.attached().get(key);
                return share != null && share.served() == share.demand();
            });
        }

        int served() {
            return demands.keySet().stream().mapToInt(key -> view.attached().get(key).served()).sum();
        }

        int demanded() {
            return demands.keySet().stream().mapToInt(key -> view.attached().get(key).demand()).sum();
        }
    }

    /**
     * The Resolution's tie breaker splits her two plants, Transwarp's core on the upper grid and Riptide's on the
     * lower: with it open each grid still carries its own core, coils and guns.
     */
    @Test
    void withTheResolutionsTieOpenEachCoreIsStillServedByItsOwnPlant() {
        var rig = spawn("resolution");
        var breakers = rig.records().stream().filter(record -> record.typeId().equals(PowerTypes.BREAKER)).toList();
        assertEquals(1, breakers.size(), "her one tie breaker");
        var tie = breakers.get(0);
        var handle = rig.ship.handle(rig.harness.systems.directory()).orElseThrow();
        assertTrue(rig.harness.systems.power().setBreaker(handle, tie.key(), false,
                rig.harness.world.tick()).isAvailable());
        var demands = demands(rig, false, true);
        hold(rig, demands, 100);
        var view = rig.harness.systems.allocation().last(rig.ship.key()).orElseThrow();
        var published = rig.harness.systems.power().published(rig.ship.key()).orElseThrow();
        assertEquals(2L, published.aggregates().values().stream().filter(a -> a.generationCapacity() > 0).count(),
                "the open tie leaves two generated grids");
        for (var core : rig.records().stream().filter(record -> WarpDriveCoreTypes.kindOf(record).isPresent())
                .toList()) {
            var share = view.attached().get(core.key());
            assertTrue(share != null && share.demand() > 0 && share.served() == share.demand(),
                    core.typeId() + " on its own plant: " + share);
        }
    }

    private record Rig(ScenarioHarness harness, ScenarioManager manager, ScenarioShip ship) {
        java.util.Collection<dev.voidcraft.model.component.ComponentRecord> records() {
            return harness.systems.registry().recordsOf(ship.key());
        }
    }

    private static Rig spawn(String id) {
        var harness = new ScenarioHarness();
        var stage = new FakeScenarioStage(harness.world);
        var manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()), harness.systems,
                stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f,
                Optional.of(UUID.fromString("00000000-0000-0000-0000-00000000c185"))).withShip(id));
        var run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), String.valueOf(run.failure()));
        harness.runUntil(manager, 200, () -> false);
        return new Rig(harness, manager, run.context().ship(shipName(id)));
    }

    private static String shipName(String id) {
        return switch (id) {
            case "endeavour" -> SandboxScenario.ENDEAVOUR;
            case "endeavour2" -> EndeavourTwoHull.SHIP_NAME;
            case "endeavour3" -> EndeavourThreeHull.SHIP_NAME;
            case "endeavour4" -> EndeavourFourHull.SHIP_NAME;
            case "endeavour5" -> EndeavourFiveHull.SHIP_NAME;
            default -> ResolutionRefit.byId(id).orElseThrow().option.name();
        };
    }

    /**
     * Every gun's burst draw (as {@code EndeavourCapitalPowerTest} counts it), every coil charging and both cores. Her
     * warp scanner (ADR-0186 B6) is not here: it is a continuous load and names its own draw to every solve.
     */
    private static Map<ComponentKey, Integer> demands(Rig rig, boolean withGuns, boolean withCores) {
        var demands = new HashMap<ComponentKey, Integer>();
        for (var record : rig.records()) {
            int draw = 0;
            if (withGuns) {
                draw = WeaponTypes.kindOf(record.typeId())
                        .map(kind -> WeaponTuning.forKind(kind, record.grade()).chargeRateWattsPerTick())
                        .orElse(0);
                if (record.typeId().equals(WeaponTypes.BEAM_MOUNT)) {
                    draw += 730;
                } else if (record.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
                    draw = LauncherTuning.forKind(MunitionKind.TORPEDO, record.grade()).launchPowerWatts();
                } else if (record.typeId().equals(PointDefenseTypes.MOUNT)) {
                    draw = PointDefenseTuning.forGrade(record.grade()).engagementPowerWatts();
                }
            }
            if (WarpCoilTypes.isCoil(record)) {
                draw = WarpCoilTypes.tuningFor(record.grade()).chargeWatts();
            }
            var kind = WarpDriveCoreTypes.kindOf(record);
            if (kind.isPresent() && withCores) {
                draw = WarpDriveRatings.coreWatts(record.grade());
            }
            if (draw > 0) {
                demands.put(record.key(), draw);
            }
        }
        return demands;
    }

    private static void hold(Rig rig, Map<ComponentKey, Integer> demands, int ticks) {
        var handle = rig.ship.handle(rig.harness.systems.directory()).orElseThrow();
        var types = new HashMap<ComponentKey, Object>();
        rig.records().forEach(record -> types.put(record.key(), record.typeId()));
        for (int tick = 0; tick < ticks; tick++) {
            demands.forEach((key, watts) -> assertTrue(
                    rig.harness.systems.allocation().reserveTransient(handle, key, watts).isAvailable(),
                    "reservation " + key + " " + types.get(key)));
            rig.harness.step(rig.manager);
        }
    }
}
