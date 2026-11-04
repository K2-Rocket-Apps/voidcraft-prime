package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.shield.ShieldEmitterMount;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.domain.component.GradedBlocks;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The owner's shield-stacking test on the real Endeavour (ADR-0048 Amendment 1): thirty standard emitters set on her
 * roof beside her Dorsal emitter, each with its own capital reactor core on top, then 1,000 energy into her Dorsal
 * face.
 *
 * <p>Before the amendment an emitter's face came from its position against her fitted field box, which is 30 m wide,
 * 51 m long and 13 m tall: only the middle strip of her roof is Dorsal by that measure, so a third of the roof
 * emitters went to her port and starboard faces and the Dorsal face stayed far smaller than what was built on it.
 * Placed by a player, each is on top of her, and helps her Dorsal face.
 */
class EndeavourShieldStackingTest {

    private static final BlockTypeId CAPITAL_CORE =
            GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.CAPITAL);
    private static final int STACK = 30;

    @Test
    @DisplayName("thirty roof emitters, each with its own capital core, all shield Dorsal, which takes 1000 for 1000")
    void thirtyRoofEmittersStackOnHerDorsalFace() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(UUID.randomUUID()),
                OptionalInt.empty(), Optional.of(CommandShips.ENDEAVOUR.id())));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + stage.announcements());
        ScenarioShip ship = run.context().ship(SandboxScenario.ENDEAVOUR);
        ScenarioReadouts read = new ScenarioReadouts(run.context().systems());

        ShieldRegionState asBuilt = read.region(ship.key(), ShieldRegion.DORSAL).orElseThrow();
        assertEquals(1, asBuilt.emitters().size(), "she is built with one Dorsal emitter");
        BlockCell dorsal = harness.registry.get(asBuilt.emitters().get(0), ship.key()).orElseThrow().placement().cell();
        BlockCell origin = dorsal.offset(-EndeavourHull.DORSAL_EMITTER.x(), -EndeavourHull.DORSAL_EMITTER.y(),
                -EndeavourHull.DORSAL_EMITTER.z());

        // Her own Dorsal emitter is replaced by one put on her roof by hand, and 29 more beside it on the roof columns
        // nearest it, two apart, each sitting on the column's top block with a capital core on top of it.
        harness.world.sectionReads(true);
        harness.world.authorBlockChange(ship.key(), byHand(dorsal));
        harness.world.authorBlockChange(ship.key(), new BlockMutation.SetBlock(dorsal.offset(0, 1, 0), CAPITAL_CORE));
        for (BlockCell cell : roofCells(STACK - 1)) {
            BlockCell emitter = cell.offset(origin.x(), origin.y(), origin.z());
            harness.world.authorBlockChange(ship.key(), byHand(emitter));
            harness.world.authorBlockChange(ship.key(),
                    new BlockMutation.SetBlock(emitter.offset(0, 1, 0), CAPITAL_CORE));
        }
        int capacity = STACK * ShieldTuning.defaults().perEmitterCapacityWattTicks();
        harness.runUntil(manager, 2_000, () -> read.region(ship.key(), ShieldRegion.DORSAL)
                .map(state -> state.capacity() == capacity && state.charge() == capacity).orElse(false));

        ShieldRegionState full = read.region(ship.key(), ShieldRegion.DORSAL).orElseThrow();
        assertEquals(STACK, full.emitters().size(), "every emitter on her roof shields Dorsal: " + full);
        assertEquals(capacity, full.capacity(), 0.0, "thirty standard emitters hold thirty thousand");
        assertEquals(capacity, full.charge(), 0.0, "and her plant fills them");
        for (ShieldRegion side : List.of(ShieldRegion.PORT, ShieldRegion.STARBOARD, ShieldRegion.FORWARD,
                ShieldRegion.AFT, ShieldRegion.VENTRAL)) {
            assertEquals(1, read.region(ship.key(), side).orElseThrow().emitters().size(),
                    side + " keeps exactly the emitter she was built with");
        }

        var hit = harness.shieldPower.applyTestImpact(harness.world.handleOf(ship.key()), ShieldRegion.DORSAL, 1_000,
                ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ, harness.tick()).orElseThrow();
        assertEquals(1_000, hit.absorbedEnergy(), "the face absorbs the whole hit");
        assertEquals(0, hit.overflowEnergy());
        assertEquals(capacity - 1_000, hit.next().charge(), 0.0, "and keeps 29/30 of its charge, 97%");
        assertTrue(!hit.collapsedThisImpact());
    }

    @Test
    @DisplayName("her roof cells are written for the live smoke, so both runs stack on the same cells")
    void writesHerRoofForTheLiveSmoke() throws java.io.IOException {
        // scripts/shield-emitter-stacking-smoke.py --layout roof reads this file: the live run has no blueprint.
        StringBuilder out = new StringBuilder();
        for (BlockCell cell : roofCells(STACK - 1)) {
            out.append(cell.x()).append(',').append(cell.y()).append(',').append(cell.z()).append('\n');
        }
        java.nio.file.Path file = java.nio.file.Path.of(System.getProperty("user.dir"), "build", "endeavour-roof.csv");
        java.nio.file.Files.createDirectories(file.getParent());
        java.nio.file.Files.writeString(file, out);
        assertEquals(STACK - 1, java.nio.file.Files.readAllLines(file).size());
    }

    /** A standard emitter as a player's placement leaves it: its block remembers it was placed by hand. */
    private static BlockMutation byHand(BlockCell cell) {
        return new BlockMutation.SetBlock(cell, ShieldEmitterTypes.EMITTER_BLOCK, Optional.empty(),
                BlockProperties.of(Map.of(ShieldEmitterMount.PLACED_PROPERTY, "true")));
    }

    /**
     * Hull-relative cells on top of her roof nearest her Dorsal emitter: one above each column's highest block, on
     * columns two apart so no core touches another emitter.
     */
    static List<BlockCell> roofCells(int count) {
        Map<Long, Integer> top = new HashMap<>();
        for (BlockCell cell : EndeavourHull.blueprint().blocks().keySet()) {
            top.merge(column(cell.x(), cell.z()), cell.y(), Math::max);
        }
        BlockCell dorsal = EndeavourHull.DORSAL_EMITTER;
        List<BlockCell> cells = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : top.entrySet()) {
            int x = (int) (entry.getKey() >> 32);
            int z = (int) (long) entry.getKey();
            if (Math.floorMod(x - dorsal.x(), 2) == 0 && Math.floorMod(z - dorsal.z(), 2) == 0
                    && !(x == dorsal.x() && z == dorsal.z())) {
                cells.add(new BlockCell(x, entry.getValue() + 1, z));
            }
        }
        cells.sort(Comparator.<BlockCell>comparingInt(c -> (c.x() - dorsal.x()) * (c.x() - dorsal.x())
                + (c.z() - dorsal.z()) * (c.z() - dorsal.z()))
                .thenComparingInt(BlockCell::x).thenComparingInt(BlockCell::z));
        return List.copyOf(cells.subList(0, count));
    }

    private static long column(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }
}
