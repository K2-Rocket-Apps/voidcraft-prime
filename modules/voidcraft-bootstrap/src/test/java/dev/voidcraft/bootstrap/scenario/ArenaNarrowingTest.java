package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Narrowing an arena to its ground keeps a chunk round each pad, but never a chunk the arena did not hold: on
 * 2026-12-30 the USS Aeternum's three pads, which cover most of her 197 by 257 block arena, came out at 247 chunks of
 * its 221, the margins reaching past its edges.
 */
class ArenaNarrowingTest {

    @Test
    @DisplayName("three pads over most of a 197 x 257 arena are held in no more chunks than the arena")
    void theGroundIsNeverMoreThanTheArena() {
        BlockRegion arena = BlockRegion.between(new BlockCell(20_902, 64, 40_024), new BlockCell(21_098, 96, 40_280));
        List<BlockRegion> pads = List.of(
                BlockRegion.between(new BlockCell(20_910, 64, 40_030), new BlockCell(21_090, 64, 40_110)),
                BlockRegion.between(new BlockCell(20_910, 64, 40_112), new BlockCell(21_090, 64, 40_192)),
                BlockRegion.between(new BlockCell(20_910, 64, 40_194), new BlockCell(21_090, 64, 40_274)));
        Set<Long> held = new HashSet<>();
        for (BlockRegion pad : pads) {
            held.addAll(chunks(ScenarioBuild.groundHold(pad, Optional.of(arena))));
        }
        Set<Long> unclipped = new HashSet<>();
        for (BlockRegion pad : pads) {
            unclipped.addAll(chunks(ScenarioBuild.groundHold(pad, Optional.empty())));
        }
        int arenaChunks = chunks(arena).size();
        assertTrue(unclipped.size() > arenaChunks, "the case must reach past the arena: " + unclipped.size());
        assertTrue(chunks(arena).containsAll(held), "a held chunk outside the arena");
        assertTrue(held.size() <= arenaChunks, held.size() + " of " + arenaChunks);
    }

    @Test
    @DisplayName("a pad keeps its margin inside the arena, and the pad itself is held whole even past its edge")
    void thePadAndItsMarginInsideTheArenaAreKept() {
        BlockRegion arena = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(255, 32, 255));
        BlockRegion inside = BlockRegion.between(new BlockCell(100, 4, 100), new BlockCell(120, 4, 130));
        assertEquals(BlockRegion.between(new BlockCell(84, 4, 84), new BlockCell(136, 4, 146)),
                ScenarioBuild.groundHold(inside, Optional.of(arena)));
        BlockRegion straddling = BlockRegion.between(new BlockCell(-10, 4, 250), new BlockCell(10, 4, 270));
        assertEquals(BlockRegion.between(new BlockCell(-10, 4, 234), new BlockCell(26, 4, 270)),
                ScenarioBuild.groundHold(straddling, Optional.of(arena)));
        assertEquals(BlockRegion.between(new BlockCell(-26, 4, 234), new BlockCell(26, 4, 286)),
                ScenarioBuild.groundHold(straddling, Optional.empty()));
    }

    @Test
    @DisplayName("narrowing through the run's own step keeps a pad whole and no chunk the run did not hold, when it "
            + "held less than its survey")
    void theStepKeepsNoChunkTheRunDidNotHold() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        Set<Long> held = new HashSet<>();
        Set<Long> pad = new HashSet<>();
        ScenarioDefinition definition = new ScenarioDefinition() {
            @Override public String id() { return "narrow-held"; }
            @Override public String title() { return "Narrow held"; }
            @Override public String summary() { return "An arena held in less than its survey, then narrowed"; }
            @Override public ArenaPlan arena() { return new ArenaPlan(-100, 100, -100, 100, 32); }
            @Override public boolean guardsArena() { return false; }
            @Override public List<ScenarioStep> script(ScenarioRun run) {
                return List.of(ScenarioBuild.survey(),
                        ScenarioBuild.pad(ScenarioLifecycle.SETUP, "pad", r -> padAt(r)),
                        ScenarioStep.act(ScenarioLifecycle.SETUP, "hold-less", "hold only round the pad", r -> {
                            ScenarioContext ctx = r.context();
                            ctx.arenaChunks().forEach(ctx.stage()::release);
                            BlockRegion box = padAt(r);
                            // What a spawn's clearance holds: the pad and 4 blocks round it, less than its margin.
                            ScenarioStage.ForcedChunks forced = ctx.stage().forceLoad(ctx.dimension(),
                                    box.min().x() - 4, box.min().z() - 4, box.max().x() + 4, box.max().z() + 4);
                            ctx.arenaChunks(List.of(forced));
                            held.addAll(forced.chunks());
                            pad.addAll(packed(box));
                        }),
                        ScenarioBuild.keepGroundLoaded(),
                        ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""));
            }
        };
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(definition), harness.systems,
                stage);
        harness.step(null);
        manager.start(definition.id(), new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.empty(), OptionalInt.empty()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 400, () -> run.lifecycle().ended()
                || run.currentStep().map(step -> step.label().equals("wait")).orElse(false));
        assertEquals("", run.failure());
        assertFalse(held.isEmpty());
        Set<Long> kept = new HashSet<>(stage.forcedChunks(FakeShipWorld.OVERWORLD));
        assertTrue(kept.containsAll(pad), "every chunk of the pad is kept");
        Set<Long> extra = new HashSet<>(kept);
        extra.removeAll(held);
        extra.removeAll(pad);
        assertTrue(extra.isEmpty(), extra.size() + " chunks kept that the run never held");
        manager.stop();
    }

    /** A 9 by 9 pad whose 16-block margin reaches chunks a 4-block clearance does not. */
    private static BlockRegion padAt(ScenarioRun run) {
        BlockCell cell = run.context().requireSite().cell(0, 0, 0);
        return BlockRegion.between(new BlockCell(cell.x() - 4, cell.y(), cell.z() - 4),
                new BlockCell(cell.x() + 4, cell.y(), cell.z() + 4));
    }

    private static Set<Long> packed(BlockRegion region) {
        Set<Long> chunks = new HashSet<>();
        for (int cx = region.min().x() >> 4; cx <= region.max().x() >> 4; cx++) {
            for (int cz = region.min().z() >> 4; cz <= region.max().z() >> 4; cz++) {
                chunks.add((cx & 0xffffffffL) | ((long) cz << 32));
            }
        }
        return chunks;
    }

    private static Set<Long> chunks(BlockRegion region) {
        Set<Long> chunks = new HashSet<>();
        for (int cx = Math.floorDiv(region.min().x(), 16); cx <= Math.floorDiv(region.max().x(), 16); cx++) {
            for (int cz = Math.floorDiv(region.min().z(), 16); cz <= Math.floorDiv(region.max().z(), 16); cz++) {
                chunks.add(((long) cx << 32) ^ (cz & 0xFFFFFFFFL));
            }
        }
        return chunks;
    }
}
