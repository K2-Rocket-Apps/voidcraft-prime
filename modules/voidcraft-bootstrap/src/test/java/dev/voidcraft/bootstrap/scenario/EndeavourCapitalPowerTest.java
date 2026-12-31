package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.SealCatalog;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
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

    /**
     * The swap changed what stands in five cells, not where: four cores went capital and one cross-branch conduit
     * became plating. Rebuilt as it was, the hull holds the same sealed air, counted by the production seal rules.
     */
    @ParameterizedTest
    @ValueSource(strings = {"endeavour", "endeavour3"})
    void interiorAirIsUnchanged(String id) {
        Blueprint now = id.equals("endeavour") ? EndeavourHull.blueprint() : EndeavourThreeHull.blueprint();
        Blueprint before = id.equals("endeavour") ? EndeavourHull.blueprint() : EndeavourThreeHull.blueprint();
        for (BlockCell core : EndeavourHull.WARP_CORE) {
            before.set(core, PowerTypes.REACTOR_CORE_BLOCK);
        }
        BlockCell cut = EndeavourHull.BREAKER.offset(0, 0, -1);
        assertEquals(EndeavourHull.PLATING, now.blocks().get(cut).type());
        before.set(cut, EndeavourHull.CONDUIT);
        assertEquals(now.size(), before.size());
        int air = sealedAir(now);
        System.out.printf("%s sealed air %d cells%n", id, air);
        assertTrue(air > 1_000, "the count must see her rooms");
        assertEquals(sealedAir(before), air);
    }

    /** Air cells in her box that no air path joins to the outside. */
    private static int sealedAir(Blueprint hull) {
        SealCatalog seals = ProductionSealCatalog.create();
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        hull.blocks().keySet().forEach(c -> {
            int[] p = {c.x(), c.y(), c.z()};
            for (int k = 0; k < 3; k++) {
                lo[k] = Math.min(lo[k], p[k] - 1);
                hi[k] = Math.max(hi[k], p[k] + 1);
            }
        });
        java.util.function.Predicate<BlockCell> open = c -> {
            var block = hull.blocks().get(c);
            return block == null || seals.classify(new BlockSample(c, block.type(), true, block.facing()))
                    .substance() == CellSubstance.AIR;
        };
        Set<BlockCell> outside = new HashSet<>();
        var queue = new ArrayDeque<BlockCell>();
        BlockCell corner = new BlockCell(lo[0], lo[1], lo[2]);
        outside.add(corner);
        queue.add(corner);
        int[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            BlockCell at = queue.poll();
            for (int[] d : faces) {
                BlockCell next = at.offset(d[0], d[1], d[2]);
                if (next.x() < lo[0] || next.y() < lo[1] || next.z() < lo[2] || next.x() > hi[0]
                        || next.y() > hi[1] || next.z() > hi[2] || !open.test(next) || !outside.add(next)) {
                    continue;
                }
                queue.add(next);
            }
        }
        int sealed = 0;
        for (int x = lo[0]; x <= hi[0]; x++) {
            for (int y = lo[1]; y <= hi[1]; y++) {
                for (int z = lo[2]; z <= hi[2]; z++) {
                    BlockCell c = new BlockCell(x, y, z);
                    if (open.test(c) && !outside.contains(c)) {
                        sealed++;
                    }
                }
            }
        }
        return sealed;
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
        var ship = run.context().ship(id.equals("endeavour") ? SandboxScenario.ENDEAVOUR
                : EndeavourThreeHull.SHIP_NAME);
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
