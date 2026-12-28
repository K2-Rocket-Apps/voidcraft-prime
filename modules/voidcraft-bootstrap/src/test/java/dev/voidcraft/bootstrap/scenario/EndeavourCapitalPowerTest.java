package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EndeavourCapitalPowerTest {

    @ParameterizedTest
    @ValueSource(strings = {"endeavour", "endeavour3"})
    void theRefitKeepsTheFourCoreCells(String id) {
        Blueprint hull = id.equals("endeavour") ? EndeavourHull.blueprint() : EndeavourThreeHull.blueprint();
        var capitalCore = GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.CAPITAL);
        assertEquals(2_388, hull.size());
        assertEquals(4, hull.blocks().values().stream()
                .filter(p -> p.type().equals(capitalCore)).count());
        for (var cell : EndeavourHull.WARP_CORE) {
            assertEquals(capitalCore, hull.blocks().get(cell).type(), cell.toString());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"endeavour", "endeavour3"})
    void aSandboxSpawnHasFourCoolableCapitalReactorsAndSparePower(String id) {
        var harness = new ScenarioHarness();
        var stage = new FakeScenarioStage(harness.world);
        var manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()), harness.systems,
                stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f,
                Optional.of(UUID.fromString("00000000-0000-0000-0000-00000000a143"))).withShip(id));
        var run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), String.valueOf(run.failure()));
        var ship = run.context().ship(id.equals("endeavour") ? SandboxScenario.ENDEAVOUR : EndeavourThreeHull.SHIP_NAME);
        harness.runUntil(manager, 200, () -> false);
        var records = harness.systems.registry().recordsOf(ship.key());
        long cores = records.stream().filter(record -> record.typeId().equals(PowerTypes.GENERATOR))
                .filter(record -> record.grade() == ComponentGrade.CAPITAL).count();
        assertEquals(4, cores);
        var published = harness.systems.power().published(ship.key()).orElseThrow();
        assertEquals(16_384, published.aggregates().values().stream().mapToInt(a -> a.generationCapacity()).sum());
        var demands = new HashMap<dev.voidcraft.model.component.ComponentKey, Integer>();
        for (var record : records) {
            int draw = WeaponTypes.kindOf(record.typeId())
                    .map(kind -> WeaponTuning.forKind(kind, record.grade()).chargeRateWattsPerTick())
                    .orElse(0);
            if (record.typeId().equals(WeaponTypes.BEAM_MOUNT)) {
                draw += 730;
            } else if (record.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
                draw = LauncherTuning.forKind(MunitionKind.TORPEDO, record.grade()).launchPowerWatts();
            } else if (record.typeId().equals(PointDefenseTypes.MOUNT)) {
                draw = PointDefenseTuning.forGrade(record.grade()).engagementPowerWatts();
            }
            if (draw > 0) {
                demands.put(record.key(), draw);
            }
        }
        var handle = ship.handle(harness.systems.directory()).orElseThrow();
        for (int tick = 0; tick < 100; tick++) {
            demands.forEach((key, watts) ->
                    assertTrue(harness.systems.allocation().reserveTransient(handle, key, watts).isAvailable()));
            harness.step(manager);
        }
        var view = harness.systems.allocation().last(ship.key()).orElseThrow();
        assertEquals(PowerDegradeReason.NONE, view.degrade());
        demands.forEach((key, watts) -> {
            var share = view.attached().get(key);
            assertTrue(share.demand() >= watts, "the draw must reach the allocation");
            assertEquals(share.demand(), share.served());
        });
        for (var flow : view.flows().values()) {
            var aggregate = published.aggregates().get(flow.network());
            int rating = OverloadMath.networkRating(aggregate, ReactorTuning.defaults());
            if (OverloadMath.overloadEvaluated(aggregate.conduitCount(), aggregate.breakerCount())) {
                assertTrue(flow.consumption() + flow.storageCharge() <= rating);
            }
        }
        System.out.printf("%s plant=16,384 W, burst demand=%d W, served=%d W%n", id,
                view.attached().values().stream().mapToInt(share -> share.demand()).sum(),
                view.attached().values().stream().mapToInt(share -> share.served()).sum());
    }
}
