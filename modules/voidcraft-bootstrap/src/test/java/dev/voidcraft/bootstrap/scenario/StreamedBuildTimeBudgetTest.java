package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * A streamed hull's time budget spreads her build over more ticks and changes nothing else. On the owner's machine the
 * USS Cosco's 344 plans went in five a tick, 250 to 578 ms of the server thread a tick for 64 ticks. With a time budget
 * a tick takes no further plan once its budget is spent, and at least one: a budget of one nanosecond is exactly one
 * plan a tick, whatever the machine. Built that way, the Aeternum must go in as the same plans holding the same blocks,
 * one a tick, where without it they go in several a tick.
 */
class StreamedBuildTimeBudgetTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000b0d6");
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);
    private static final Pattern BUILT = Pattern.compile("built: (\\d+) blocks in (\\d+) plans over (\\d+) ticks");

    @Test
    void aTimeBudgetPutsInTheSamePlansOneATick() {
        Built unbudgeted = build(0L);
        Built budgeted = build(1L);
        assertEquals(unbudgeted.blocks(), budgeted.blocks(), "the same number of blocks");
        assertEquals(unbudgeted.plans(), budgeted.plans(), "the same plans");
        assertTrue(unbudgeted.ticks() < unbudgeted.plans(),
                "without a budget several plans go in a tick: " + unbudgeted);
        // The summary counts the ticks after the first, so one plan a tick is plans - 1 of them.
        assertTrue(budgeted.ticks() >= budgeted.plans() - 1, "with one, one plan a tick at most: " + budgeted);
        assertEquals(unbudgeted.placed(), budgeted.placed(), "every block the same, in the same place");
    }

    private static Built build(long nanosPerTick) {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        stage.configureBuild(new ScenarioStage.BuildTuning(ScenarioBuild.DEFAULT_BUILD_MUTATIONS_PER_TICK, false,
                nanosPerTick));
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        harness.step(null);
        List<String> told = spawns.spawn("aeternum", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        assertTrue(told.get(0).startsWith("Spawning the "), told.toString());
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(null, 20_000, () -> spawns.built(number) || spawns.count() == 0);
        String transcript = String.join("\n", stage.announcements());
        assertTrue(spawns.built(number), "she was built: " + spawns.spawned() + "\n" + transcript);
        Matcher built = BUILT.matcher(transcript);
        assertTrue(built.find(), transcript);
        ScenarioShip ship = spawns.ship(number).orElseThrow();
        return new Built(Long.parseLong(built.group(1)), Integer.parseInt(built.group(2)),
                Integer.parseInt(built.group(3)), relative(harness.world.placedBlocks(ship.key())));
    }

    /** Her blocks from her lowest corner, so two builds compare wherever each shipyard put her. */
    private static Map<BlockCell, BlockTypeId> relative(Map<BlockCell, BlockTypeId> placed) {
        int x = Integer.MAX_VALUE;
        int y = Integer.MAX_VALUE;
        int z = Integer.MAX_VALUE;
        for (BlockCell cell : placed.keySet()) {
            x = Math.min(x, cell.x());
            y = Math.min(y, cell.y());
            z = Math.min(z, cell.z());
        }
        Map<BlockCell, BlockTypeId> from = new HashMap<>();
        for (Map.Entry<BlockCell, BlockTypeId> entry : placed.entrySet()) {
            BlockCell cell = entry.getKey();
            from.put(new BlockCell(cell.x() - x, cell.y() - y, cell.z() - z), entry.getValue());
        }
        return from;
    }

    private record Built(long blocks, int plans, int ticks, Map<BlockCell, BlockTypeId> placed) {
        @Override
        public String toString() {
            return blocks + " blocks in " + plans + " plans over " + ticks + " ticks";
        }
    }
}
