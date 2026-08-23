package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.fixture.HullFixtureWorld;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Instrument-mode measurements for the Issue #28 production path. These are per-tick sampling and
 * publication figures on this host, not ADR-0003 tick-budget claims: only {@code ref-server} may
 * claim a phase budget, and it remains unregistered. Every scenario prints an {@code issue-28}
 * evidence line.
 *
 * <p>What the numbers are for is the shape of the cost, and the shape is the whole argument of
 * ADR-0032 D4 carried into production: an idle ship samples nothing, a localized edit samples its
 * own region rather than the ship, a door cycle re-reads only the door's own cell, and a
 * whole-extent walk happens at admission and at the lifecycle events that force a rebuild —
 * never on an ordinary edit.
 */
class CompartmentProductionBenchmarkTest {

    private static final ShipKey SHIP = new ShipKey(2810L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    /**
     * A lattice of sealed rooms at pitch 4, the same shape Issue #27's tier fixtures use, so the
     * production figures below sit beside its engine figures rather than beside nothing.
     *
     * @param nx rooms along x
     * @param ny rooms along y
     * @param nz rooms along z
     * @return the scenario, not yet admitted
     */
    private static AtmosphereScenario lattice(int nx, int ny, int nz) {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        int pitch = 4;
        int sx = nx * pitch + 1;
        int sy = ny * pitch + 1;
        int sz = nz * pitch + 1;
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    if (x % pitch == 0 || y % pitch == 0 || z % pitch == 0) {
                        scenario.world.place(
                                SHIP, new BlockCell(x, y, z), AtmosphereTypes.HULL_PLATING);
                    }
                }
            }
        }
        scenario.extent(ORIGIN, new BlockCell(sx - 1, sy - 1, sz - 1));
        return scenario;
    }

    /** Issue #27's own per-ship tier fixtures, which are ADR-0003's per-ship compartment counts. */
    private static final int[][] TIERS = {{5, 3, 2}, {10, 6, 5}, {12, 10, 10}};

    private static final String[] TIER_NAMES = {"ship-patrol", "ship-capital", "ship-mega"};

    @Test
    @DisplayName("every tier walks its extent once, then costs one sample per localized edit")
    void tierFixturesAreBoundedAndLocal() {
        for (int tier = 0; tier < TIERS.length; tier++) {
            AtmosphereScenario scenario = lattice(TIERS[tier][0], TIERS[tier][1], TIERS[tier][2]);
            int compartments = TIERS[tier][0] * TIERS[tier][1] * TIERS[tier][2];
            long extentCells = scenario.extent.cellCount();
            scenario.admit();

            int passes = 0;
            long build = 0L;
            long start = System.nanoTime();
            while (scenario.system.dirty(SHIP) && passes <= 1 << 20) {
                scenario.world.advanceTick();
                build += scenario.system.applyStructureEvents(
                        scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
                scenario.system.pumpTopology();
                passes++;
            }
            long buildNanos = System.nanoTime() - start;
            assertEquals(
                    compartments,
                    scenario.system.published(SHIP).orElseThrow().compartments().size(),
                    TIER_NAMES[tier] + " should publish one compartment per room");

            long idle = 0L;
            for (int tick = 0; tick < 100; tick++) {
                scenario.world.advanceTick();
                idle += scenario.system.applyStructureEvents(
                        scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
                scenario.system.pumpTopology();
            }

            Random random = new Random(28_2812L + tier);
            long[] edits = new long[31];
            for (int edit = 0; edit < edits.length; edit++) {
                BlockCell cell = new BlockCell(
                        1 + random.nextInt(TIERS[tier][0] * 4 - 1),
                        1 + random.nextInt(TIERS[tier][1] * 4 - 1),
                        1 + random.nextInt(TIERS[tier][2] * 4 - 1));
                scenario.world.authoredEdit(
                        scenario.handle,
                        cell,
                        edit % 2 == 0 ? BlockTypeId.AIR : AtmosphereTypes.HULL_PLATING);
                long sampled = 0L;
                while (scenario.system.dirty(SHIP)) {
                    scenario.world.advanceTick();
                    sampled += scenario.system.applyStructureEvents(
                            scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
                    scenario.system.pumpTopology();
                }
                edits[edit] = sampled;
            }
            Arrays.sort(edits);
            System.out.println(String.format(
                    Locale.ROOT,
                    "issue-28 tier=%s compartments=%d extentCells=%d build=%d buildPasses=%d "
                            + "buildNs=%d idleTicks=100 idleSampled=%d editP50=%d editMax=%d",
                    TIER_NAMES[tier], compartments, extentCells, build, passes, buildNanos,
                    idle, edits[edits.length / 2], edits[edits.length - 1]));
            assertEquals(extentCells, build, TIER_NAMES[tier] + " walks its extent once");
            assertEquals(0L, idle, TIER_NAMES[tier] + " costs nothing while idle");
            assertEquals(1L, edits[edits.length - 1], TIER_NAMES[tier] + " edits stay local");
            scenario.assertMatchesOracle();
        }
    }

    @Test
    @DisplayName("a catastrophic breach costs its own cells at capital scale")
    void catastrophicBreachAtCapitalScale() {
        AtmosphereScenario scenario = lattice(10, 6, 5);
        scenario.admit();
        while (scenario.system.dirty(SHIP)) {
            scenario.world.advanceTick();
            scenario.system.applyStructureEvents(
                    scenario.world.tick(), AtmosphereScenario.CELL_BUDGET);
            scenario.system.pumpTopology();
        }

        // A 9x9 patch of one hull face removed by one plan: ADR-0003's catastrophic-breach shape.
        java.util.List<BlockCell> cells = new java.util.ArrayList<>();
        java.util.List<dev.voidcraft.model.block.BlockMutation> mutations =
                new java.util.ArrayList<>();
        for (int y = 8; y < 17; y++) {
            for (int z = 8; z < 17; z++) {
                BlockCell cell = new BlockCell(0, y, z);
                cells.add(cell);
                mutations.add(new dev.voidcraft.model.block.BlockMutation.RemoveBlock(cell));
            }
        }
        scenario.world.silentEdit(SHIP, mutations);
        long start = System.nanoTime();
        scenario.system.onDamageCommitted(
                new dev.voidcraft.model.damage.DamagePlan(
                        dev.voidcraft.model.damage.DamagePlan.SCHEMA_VERSION,
                        scenario.handle,
                        1L,
                        1L,
                        dev.voidcraft.model.damage.DamageKind.BLAST,
                        "catastrophic",
                        mutations,
                        java.util.List.of(),
                        dev.voidcraft.model.damage.EnergyAccount.afterShield(64, 0, 1000),
                        new dev.voidcraft.model.damage.SplitObservation(
                                dev.voidcraft.model.damage.PartitionVerdict.CONNECTED, 0, 1),
                        cells,
                        java.util.List.of(),
                        false),
                scenario.world.tick());
        long sampled = 0L;
        int passes = 0;
        while (scenario.system.dirty(SHIP)) {
            scenario.world.advanceTick();
            sampled += scenario.system.applyStructureEvents(
                    scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
            scenario.system.pumpTopology();
            passes++;
        }
        long nanos = System.nanoTime() - start;
        System.out.println(String.format(
                Locale.ROOT,
                "issue-28 catastrophic-breach tier=ship-capital breachCells=%d sampled=%d "
                        + "durableBreaches=%d passes=%d ns=%d",
                cells.size(), sampled, scenario.system.breachCells(SHIP).size(), passes, nanos));
        assertEquals((long) cells.size(), sampled, "a plan's cells, not the volume they span");
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("the initial index build is bounded per tick and samples the extent exactly once")
    void initialBuildIsBoundedAndSinglePass() {
        AtmosphereScenario scenario = lattice(3, 3, 3);
        int span = 13;
        scenario.admit();

        int passes = 0;
        long sampled = 0L;
        long start = System.nanoTime();
        while (scenario.system.dirty(SHIP)) {
            scenario.world.advanceTick();
            AtmosphereTickResult result = scenario.system.applyStructureEvents(
                    scenario.world.tick(), 512);
            scenario.system.pumpTopology();
            assertTrue(result.sampled() <= 512 + HullFixtureWorld.MAX_SAMPLE_CELLS,
                    "a pump may overshoot by at most one sample batch, sampled "
                            + result.sampled());
            sampled += result.sampled();
            passes++;
            if (passes > 4_096) {
                break;
            }
        }
        long nanos = System.nanoTime() - start;
        long extentCells = (long) span * span * span;
        System.out.println(String.format(
                Locale.ROOT,
                "issue-28 initial-build extentCells=%d sampled=%d passes=%d budget=512 ns=%d",
                extentCells, sampled, passes, nanos));
        assertEquals(extentCells, sampled, "the extent is walked exactly once");
        assertTrue(passes > 1, "a bounded build takes more than one tick at this budget");
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("an idle ship samples nothing and pumps nothing, tick after tick")
    void idleShipsAreFree() {
        AtmosphereScenario scenario = lattice(3, 3, 3);
        scenario.admit();
        scenario.settle();

        long sampled = 0L;
        long visits = 0L;
        long start = System.nanoTime();
        for (int tick = 0; tick < 1_000; tick++) {
            scenario.world.advanceTick();
            sampled += scenario.system.applyStructureEvents(
                    scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
            visits += scenario.system.pumpTopology().syncVisits();
        }
        long nanos = System.nanoTime() - start;
        System.out.println(String.format(
                Locale.ROOT,
                "issue-28 idle-ship ticks=1000 sampled=%d syncVisits=%d ns=%d",
                sampled, visits, nanos));
        assertEquals(0L, sampled);
        assertEquals(0L, visits);
    }

    @Test
    @DisplayName("a localized authored edit samples its own region, never the ship")
    void localizedEditsAreLocal() {
        AtmosphereScenario scenario = lattice(3, 3, 3);
        scenario.admit();
        scenario.settle();

        Random random = new Random(28_2810L);
        long[] sampled = new long[64];
        for (int edit = 0; edit < sampled.length; edit++) {
            BlockCell cell = new BlockCell(
                    1 + random.nextInt(11), 1 + random.nextInt(11), 1 + random.nextInt(11));
            scenario.world.authoredEdit(
                    scenario.handle,
                    cell,
                    edit % 2 == 0 ? BlockTypeId.AIR : AtmosphereTypes.HULL_PLATING);
            long before = 0L;
            while (scenario.system.dirty(SHIP)) {
                scenario.world.advanceTick();
                before += scenario.system.applyStructureEvents(
                        scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
                scenario.system.pumpTopology();
            }
            sampled[edit] = before;
        }
        Arrays.sort(sampled);
        System.out.println(String.format(
                Locale.ROOT,
                "issue-28 localized-edit edits=%d sampledP50=%d sampledP95=%d sampledMax=%d "
                        + "extentCells=%d",
                sampled.length,
                sampled[sampled.length / 2],
                sampled[(int) (sampled.length * 0.95)],
                sampled[sampled.length - 1],
                13L * 13L * 13L));
        assertEquals(1L, sampled[sampled.length - 1], "one edited cell is one sampled cell");
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a door cycle re-reads one cell: its own, because the position is component state")
    void doorCyclesReadNoBlocks() {
        AtmosphereScenario scenario = lattice(2, 2, 2);
        BlockCell doorCell = new BlockCell(4, 2, 2);
        scenario.world.place(SHIP, doorCell, AtmosphereTypes.PRESSURE_DOOR);
        scenario.admit();
        scenario.settle();
        var door = scenario.placeDoor(doorCell, false);
        scenario.settle();

        long[] sampled = new long[31];
        long start = System.nanoTime();
        for (int cycle = 0; cycle < sampled.length; cycle++) {
            scenario.system.setDoor(
                    scenario.handle, door, cycle % 2 == 0, scenario.world.tick()).orElseThrow();
            long reads = 0L;
            while (scenario.system.dirty(SHIP)) {
                scenario.world.advanceTick();
                reads += scenario.system.applyStructureEvents(
                        scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).sampled();
                scenario.system.pumpTopology();
            }
            sampled[cycle] = reads;
        }
        long nanos = System.nanoTime() - start;
        Arrays.sort(sampled);
        System.out.println(String.format(
                Locale.ROOT,
                "issue-28 door-cycle cycles=%d sampledP50=%d sampledP99=%d ns=%d",
                sampled.length, sampled[sampled.length / 2], sampled[sampled.length - 1], nanos));
        assertEquals(1L, sampled[sampled.length - 1],
                "a door cycle re-reads exactly the door's own cell");
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a damage burst settles in bounded ticks and mints its breaches once")
    void damageBurstsSettle() {
        AtmosphereScenario scenario = lattice(3, 3, 3);
        scenario.admit();
        scenario.settle();

        Random random = new Random(28_2811L);
        int minted = 0;
        int passes = 0;
        long start = System.nanoTime();
        for (int burst = 0; burst < 16; burst++) {
            java.util.List<dev.voidcraft.model.block.BlockMutation> mutations =
                    new java.util.ArrayList<>();
            java.util.List<BlockCell> cells = new java.util.ArrayList<>();
            for (int shot = 0; shot < 8; shot++) {
                BlockCell cell = new BlockCell(
                        random.nextInt(13), random.nextInt(13), random.nextInt(13));
                cells.add(cell);
                mutations.add(new dev.voidcraft.model.block.BlockMutation.RemoveBlock(cell));
            }
            scenario.world.silentEdit(SHIP, mutations);
            scenario.system.onDamageCommitted(
                    new dev.voidcraft.model.damage.DamagePlan(
                            dev.voidcraft.model.damage.DamagePlan.SCHEMA_VERSION,
                            scenario.handle,
                            burst + 1L,
                            burst + 1L,
                            dev.voidcraft.model.damage.DamageKind.BLAST,
                            "benchmark",
                            mutations,
                            java.util.List.of(),
                            dev.voidcraft.model.damage.EnergyAccount.afterShield(10, 0, 1000),
                            new dev.voidcraft.model.damage.SplitObservation(
                                    dev.voidcraft.model.damage.PartitionVerdict.CONNECTED, 0, 1),
                            cells,
                            java.util.List.of(),
                            false),
                    scenario.world.tick());
            while (scenario.system.dirty(SHIP)) {
                scenario.world.advanceTick();
                minted += scenario.system.applyStructureEvents(
                        scenario.world.tick(), AtmosphereScenario.CELL_BUDGET).minted();
                scenario.system.pumpTopology();
                passes++;
            }
        }
        long nanos = System.nanoTime() - start;
        System.out.println(String.format(
                Locale.ROOT,
                "issue-28 damage-burst bursts=16 shotsPerBurst=8 minted=%d durableBreaches=%d "
                        + "passes=%d ns=%d",
                minted, scenario.system.breachCells(SHIP).size(), passes, nanos));
        assertTrue(passes <= 16 * 8, "each burst settles in a handful of ticks, took " + passes);
        scenario.assertMatchesOracle();
    }
}
