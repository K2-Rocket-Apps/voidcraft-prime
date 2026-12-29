package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ResolutionScenarioTest {
    private static final BlockCell LOWER_CORE = new BlockCell(-1, 2, -9);
    private static final BlockCell UPPER_CORE = new BlockCell(-1, 6, -9);
    private static final BlockCell TIE = new BlockCell(0, 3, -12);

    @ParameterizedTest
    @ValueSource(strings = {"resolution", "resolution2", "resolution3", "resolution4", "resolution5"})
    void everyResolutionIsSelectableAndFitsThePlanetCrossingLimits(String id) {
        var cast = CastHull.byId(id).orElseThrow(() -> new AssertionError("missing cast option " + id));
        assertTrue(Arrays.stream(ShipSpawnService.Kind.values()).anyMatch(kind -> kind.id.equals(id)));
        assertTrue(new SandboxScenario().ships().contains(cast.option()));
        var blueprint = cast.blueprint();
        assertEquals(3_809, blueprint.size(), "her warp scanner fills its planned cell");
        assertTrue(blueprint.size() <= PlanetTransfer.MAX_HULL_BLOCKS);
        assertEquals(10, blueprint.rooms().size());
        var bounds = blueprint.asSource().bounds();
        assertEquals(29, bounds.max().x() - bounds.min().x() + 1);
        assertEquals(14, bounds.max().y() - bounds.min().y() + 1);
        assertEquals(55, bounds.max().z() - bounds.min().z() + 1);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                var columns = new HashSet<Long>();
                for (BlockCell cell : blueprint.blocks().keySet()) {
                    long column = (long) Math.floorDiv(cell.x() + x, 16) << 32;
                    columns.add(column ^ (Math.floorDiv(cell.z() + z, 16) & 0xffffffffL));
                }
                assertTrue(columns.size() <= PlanetTransfer.MAX_COLUMNS, id + " occupies too many columns");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"resolution", "resolution2", "resolution3", "resolution4", "resolution5"})
    void theTieSeparatesTwoGeneratedGrids(String id) {
        var hull = CastHull.byId(id).orElseThrow(() -> new AssertionError("missing cast option " + id)).blueprint();
        var nodes = ShipPowerHardwareTest.nodes(hull);
        var closed = ShipPowerHardwareTest.reachable(nodes, LOWER_CORE, null);
        var lower = ShipPowerHardwareTest.reachable(nodes, LOWER_CORE, TIE);
        var upper = ShipPowerHardwareTest.reachable(nodes, UPPER_CORE, TIE);
        assertTrue(closed.containsAll(nodes.keySet()), "the closed tie feeds every conducting node");
        assertFalse(lower.contains(UPPER_CORE));
        assertEquals(4, lower.stream().filter(cell -> nodes.get(cell) == PowerNodeRole.GENERATOR).count());
        assertEquals(4, upper.stream().filter(cell -> nodes.get(cell) == PowerNodeRole.GENERATOR).count());
        assertEquals(nodes.size() - 1, lower.size() + upper.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"resolution", "resolution2", "resolution3", "resolution4", "resolution5"})
    void aSandboxResolutionSpawnsWithHerLoadsOnThePlant(String id) {
        var harness = new ScenarioHarness(UnclaimedShips.OPEN);
        var stage = new FakeScenarioStage(harness.world);
        var manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()), harness.systems,
                stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f,
                Optional.of(UUID.fromString("00000000-0000-0000-0000-00000000b143"))).withShip(id));
        var run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), String.valueOf(run.failure()));
        var cast = CastHull.byId(id).orElseThrow(() -> new AssertionError("missing cast option " + id));
        var ship = run.context().ship(cast.shipName());
        harness.runUntil(manager, 200, () -> false);
        var view = harness.systems.allocation().last(ship.key()).orElseThrow();
        assertEquals(PowerDegradeReason.NONE, view.degrade());
        int demand = view.attached().values().stream().mapToInt(share -> share.demand()).sum();
        int served = view.attached().values().stream().mapToInt(share -> share.served()).sum();
        assertEquals(0, view.isolatedDemand());
        assertTrue(demand > 0);
        assertEquals(demand, served);
    }
}
