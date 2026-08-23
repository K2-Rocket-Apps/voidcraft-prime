package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The production wiring under sustained, adversarial, and asynchronous edits. Every settled state
 * is compared against an independent full flood fill of the same mirror, so a classification bug
 * anywhere in the sample-classify-write path shows up as a divergence rather than as a plausible
 * wrong answer.
 */
class CompartmentProductionStormTest {

    private static final ShipKey SHIP = new ShipKey(2801L);
    private static final ShipKey SUCCESSOR = new ShipKey(2802L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    private static final BlockTypeId[] PALETTE = {
        AtmosphereTypes.HULL_PLATING,
        AtmosphereTypes.BULKHEAD_PLATING,
        AtmosphereTypes.ATMOSPHERE_VENT,
        AtmosphereTypes.PRESSURE_DOOR,
        AtmosphereTypes.BLAST_DOOR,
        AtmosphereTypes.VIEWPORT_PANEL,
        BlockTypeId.AIR,
        BlockTypeId.AIR,
    };

    @Test
    @DisplayName("randomized authored edits keep the production topology oracle-equal")
    void authoredStormMatchesTheOracle() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 12, 9, 9, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(11, 8, 8));
        scenario.admit();
        scenario.settle();

        Random random = new Random(28_2801L);
        for (int edit = 0; edit < 240; edit++) {
            BlockCell cell = new BlockCell(
                    random.nextInt(12), random.nextInt(9), random.nextInt(9));
            scenario.world.authoredEdit(
                    scenario.handle, cell, PALETTE[random.nextInt(PALETTE.length)]);
            if (edit % 8 == 7) {
                scenario.settle();
                scenario.assertMatchesOracle();
            }
        }
        scenario.settle();
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a damage burst settles and stays oracle-equal, breaches included")
    void damageBurstConverges() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 14, 10, 10, AtmosphereTypes.HULL_PLATING);
        for (int y = 0; y < 10; y++) {
            for (int z = 0; z < 10; z++) {
                scenario.world.place(SHIP, new BlockCell(7, y, z), AtmosphereTypes.HULL_PLATING);
            }
        }
        scenario.extent(ORIGIN, new BlockCell(13, 9, 9));
        scenario.admit();
        assertEquals(2, scenario.settle().compartments().size());

        Random random = new Random(28_2802L);
        for (int burst = 0; burst < 24; burst++) {
            List<BlockCell> cells = new ArrayList<>();
            for (int shot = 0; shot < 4; shot++) {
                cells.add(new BlockCell(
                        random.nextInt(14), random.nextInt(10), random.nextInt(10)));
            }
            blowHoles(scenario, cells);
        }
        scenario.settle();
        scenario.assertMatchesOracle();
        for (BlockCell breach : scenario.system.breachCells(SHIP)) {
            assertEquals(
                    dev.voidcraft.model.atmosphere.CellSubstance.BREACH,
                    scenario.system.grid(SHIP).orElseThrow().substanceAt(breach),
                    "a durable breach must still be a breach cell in the mirror");
        }
    }

    @Test
    @DisplayName("asynchronous publication keeps the production topology oracle-equal")
    void asyncPublicationConverges() throws Exception {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        try (ThreadPoolCompartmentJobExecutor executor =
                new ThreadPoolCompartmentJobExecutor(2, 8)) {
            scenario.scheduler.setExecutor(executor);
            scenario.world.placeBox(SHIP, ORIGIN, 20, 12, 12, AtmosphereTypes.HULL_PLATING);
            for (int y = 0; y < 12; y++) {
                for (int z = 0; z < 12; z++) {
                    scenario.world.place(
                            SHIP, new BlockCell(10, y, z), AtmosphereTypes.HULL_PLATING);
                }
            }
            scenario.extent(ORIGIN, new BlockCell(19, 11, 11));
            scenario.admit();
            scenario.settle();

            Random random = new Random(28_2803L);
            for (int edit = 0; edit < 60; edit++) {
                scenario.world.authoredEdit(
                        scenario.handle,
                        new BlockCell(random.nextInt(20), random.nextInt(12), random.nextInt(12)),
                        PALETTE[random.nextInt(PALETTE.length)]);
                scenario.world.advanceTick();
                scenario.system.applyStructureEvents(
                        scenario.world.tick(), AtmosphereScenario.CELL_BUDGET);
                scenario.system.pumpTopology();
            }
            CompartmentPublishedView settled = settleWithExecutor(scenario);
            assertFalse(settled.dirty());
            scenario.assertMatchesOracle();
        }
    }

    @Test
    @DisplayName("a region migration re-derives both ships and moves the breaches with the hull")
    void migrationSplitsBothShips() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        // Two hulls far enough apart to occupy different mirror regions, so a split can move
        // whole regions the way ADR-0032 D5 describes.
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        BlockCell sternMin = new BlockCell(16, 0, 0);
        scenario.world.placeBox(SHIP, sternMin, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(21, 4, 3));
        scenario.admit();
        assertEquals(2, scenario.settle().compartments().size());
        BlockCell hole = new BlockCell(16, 2, 2);
        blowHoles(scenario, List.of(hole));
        scenario.settle();
        assertEquals(List.of(hole), scenario.system.breachCells(SHIP));

        // The stern becomes its own ship: the same blocks, a new key, a narrower extent.
        for (int x = 16; x <= 21; x++) {
            for (int y = 0; y <= 4; y++) {
                for (int z = 0; z <= 3; z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    boolean shell = x == 16 || x == 21 || y == 0 || y == 4 || z == 0 || z == 3;
                    if (shell && !cell.equals(hole)) {
                        scenario.world.place(SUCCESSOR, cell, AtmosphereTypes.HULL_PLATING);
                    }
                }
            }
        }
        scenario.world.setExtent(SHIP, dev.voidcraft.model.space.BlockRegion.between(
                ORIGIN, new BlockCell(5, 4, 3)));
        var successor = scenario.addShip(SUCCESSOR, sternMin, new BlockCell(21, 4, 3));

        List<RegionKey> moved = new ArrayList<>();
        for (int x = 16; x <= 21; x++) {
            for (int y = 0; y <= 4; y++) {
                for (int z = 0; z <= 3; z++) {
                    RegionKey region = RegionKey.of(new BlockCell(x, y, z));
                    if (!moved.contains(region)) {
                        moved.add(region);
                    }
                }
            }
        }
        scenario.system.migrate(
                scenario.handle, successor, moved, scenario.world.tick());
        scenario.settleAll(SHIP, SUCCESSOR);

        assertEquals(1, scenario.system.published(SHIP).orElseThrow().compartments().size());
        assertEquals(1, scenario.system.published(SUCCESSOR).orElseThrow().compartments().size());
        assertTrue(scenario.system.breachCells(SHIP).isEmpty(), "the breach left with its hull");
        assertEquals(List.of(hole), scenario.system.breachCells(SUCCESSOR));
        assertTrue(
                scenario.system.published(SUCCESSOR).orElseThrow()
                        .compartments().values().iterator().next().breached());
        scenario.assertMatchesOracle(SHIP);
        scenario.assertMatchesOracle(SUCCESSOR);
    }

    @Test
    @DisplayName("a merge lands regions on a ship that already holds some, and combines breaches")
    void migrationMergesIntoAPopulatedShip() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        BlockCell sternMin = new BlockCell(16, 0, 0);
        BlockCell bowHole = new BlockCell(0, 2, 2);
        BlockCell sternHole = new BlockCell(16, 2, 2);
        // Two ships in one world, each with its own breached hull. The receiver's mirror is
        // non-empty when the regions arrive, which is the direction the split test does not cover.
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.world.placeBox(SUCCESSOR, sternMin, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        ShipHandle donor = scenario.addShip(SUCCESSOR, sternMin, new BlockCell(21, 4, 3));
        scenario.admit();
        scenario.settleAll(SHIP, SUCCESSOR);
        blowHolesFor(scenario, SHIP, scenario.handle, List.of(bowHole));
        blowHolesFor(scenario, SUCCESSOR, donor, List.of(sternHole));
        scenario.settleAll(SHIP, SUCCESSOR);
        assertEquals(List.of(bowHole), scenario.system.breachCells(SHIP));
        assertEquals(List.of(sternHole), scenario.system.breachCells(SUCCESSOR));

        // The merge: the stern's blocks now belong to the bow's ship, and its regions follow.
        for (int x = 16; x <= 21; x++) {
            for (int y = 0; y <= 4; y++) {
                for (int z = 0; z <= 3; z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    boolean shell = x == 16 || x == 21 || y == 0 || y == 4 || z == 0 || z == 3;
                    if (shell && !cell.equals(sternHole)) {
                        scenario.world.place(SHIP, cell, AtmosphereTypes.HULL_PLATING);
                    }
                }
            }
        }
        scenario.world.setExtent(SHIP, dev.voidcraft.model.space.BlockRegion.between(
                ORIGIN, new BlockCell(21, 4, 3)));
        List<RegionKey> moved = new ArrayList<>();
        for (int x = 16; x <= 21; x++) {
            for (int y = 0; y <= 4; y++) {
                for (int z = 0; z <= 3; z++) {
                    RegionKey region = RegionKey.of(new BlockCell(x, y, z));
                    if (!moved.contains(region)) {
                        moved.add(region);
                    }
                }
            }
        }
        scenario.system.migrate(donor, scenario.handle, moved, scenario.world.tick());
        scenario.settleAll(SHIP, SUCCESSOR);

        CompartmentPublishedView merged = scenario.system.published(SHIP).orElseThrow();
        assertEquals(2, merged.compartments().size(), "both hulls are now rooms of one ship");
        assertEquals(
                2L,
                merged.compartments().values().stream().filter(room -> room.breached()).count(),
                "both breaches survived the merge");
        assertEquals(2, scenario.system.breachCells(SHIP).size());
        assertTrue(scenario.system.breachCells(SUCCESSOR).isEmpty());
        scenario.assertMatchesOracle(SHIP);
    }

    private static CompartmentPublishedView settleWithExecutor(AtmosphereScenario scenario) {
        for (int pass = 0; pass < 4_096; pass++) {
            scenario.world.advanceTick();
            scenario.system.applyStructureEvents(
                    scenario.world.tick(), AtmosphereScenario.CELL_BUDGET);
            scenario.system.pumpTopology();
            CompartmentPublishedView view = scenario.system.published(SHIP).orElseThrow();
            if (!view.dirty() && !scenario.system.dirty(SHIP)) {
                return view;
            }
            Thread.onSpinWait();
        }
        throw new IllegalStateException("asynchronous topology did not settle");
    }

    private static void blowHoles(AtmosphereScenario scenario, List<BlockCell> cells) {
        blowHolesFor(scenario, SHIP, scenario.handle, cells);
    }

    private static void blowHolesFor(
            AtmosphereScenario scenario, ShipKey ship, ShipHandle handle, List<BlockCell> cells) {
        List<BlockMutation> mutations = new ArrayList<>();
        for (BlockCell cell : cells) {
            mutations.add(new BlockMutation.RemoveBlock(cell));
        }
        scenario.world.silentEdit(ship, mutations);
        scenario.system.onDamageCommitted(
                new DamagePlan(
                        DamagePlan.SCHEMA_VERSION,
                        handle,
                        1L,
                        1L,
                        DamageKind.BLAST,
                        "storm",
                        mutations,
                        List.of(),
                        EnergyAccount.afterShield(10, 0, 1000),
                        new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                        cells,
                        List.of(),
                        false),
                scenario.world.tick());
    }
}
