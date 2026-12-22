package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.match.MatchArenaLedger;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchRuntime;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #473: a match ship's blocks go in over several ticks. The first Endeavour a slow server built cost it one tick
 * of 1,468 ms, with all 2,388 of her blocks in one plan. What a tick costs depends on the machine, so these tests count
 * the blocks committed in it, and hold the ship to be the one a single commit builds.
 */
class MatchHullInStepsIntegrationTest {

    /** The most blocks one staging tick may commit, for every ship of the match together. */
    private static final int MOST_BLOCKS_A_TICK = 256;

    private static final String FIRST = "Endeavour A1";

    /** Blocks committed through the scenarios' block port since the count was last taken, and in how many plans. */
    private int blocks;
    private int plans;

    private MatchRuntimeIntegrationTest.Rig rig() {
        ScenarioHarness harness = new ScenarioHarness();
        return rig(harness, new FakeScenarioStage(harness.world), new MatchArenaLedger.InMemory());
    }

    private MatchRuntimeIntegrationTest.Rig rig(ScenarioHarness harness, FakeScenarioStage stage,
            MatchArenaLedger.Store ledger) {
        return new MatchRuntimeIntegrationTest.Rig(harness, stage, MatchRuntime.STANDARD_STAGING,
                n -> MatchDefinition.alphaFleetBattle(n).withPacing(MatchRuntimeIntegrationTest.COUNTDOWN,
                        MatchRuntimeIntegrationTest.RESULTS),
                ledger, MatchRuntimeIntegrationTest.ARENA, counted(harness));
    }

    /** The harness's systems, with every plan that is committed counted. */
    private ScenarioSystems counted(ScenarioHarness harness) {
        ShipBlockPort port = harness.world.blocks();
        ShipBlockPort counting = (ShipBlockPort) Proxy.newProxyInstance(ShipBlockPort.class.getClassLoader(),
                new Class<?>[] {ShipBlockPort.class}, (proxy, method, args) -> {
                    try {
                        Object answer = method.invoke(port, args);
                        if (method.getName().equals("commit")
                                && ((ShipResult<?>) answer).isAvailable()) {
                            blocks += ((BlockMutationPlan) args[0]).mutations().size();
                            plans++;
                        }
                        return answer;
                    } catch (InvocationTargetException thrown) {
                        throw thrown.getCause();
                    }
                });
        try {
            return ScenarioConstructionPreparationTest.withBlocks(harness.systems, counting);
        } catch (Exception broken) {
            throw new AssertionError(broken);
        }
    }

    private static void start(MatchRuntimeIntegrationTest.Rig rig, int perSide) {
        rig.runtime.start(List.of(MatchRuntimeIntegrationTest.ALICE, MatchRuntimeIntegrationTest.BOB),
                OptionalInt.of(perSide), OptionalInt.empty(), "the console");
    }

    /** Steps a match until its first ship has some of her blocks and not all, and answers which ship she is. */
    private static ShipKey untilHalfBuilt(MatchRuntimeIntegrationTest.Rig rig) {
        int whole = EndeavourHull.blueprint().size();
        for (int tick = 0; tick < 600 && rig.runtime.state() == MatchState.STAGING; tick++) {
            rig.harness.step(null);
            List<ScenarioShip> ships = rig.runtime.run().orElseThrow().context().ships();
            if (!ships.isEmpty()) {
                int stands = blocksOf(rig.harness, ships.get(0).key());
                if (stands > whole / 4 && stands < whole * 3 / 4) {
                    return ships.get(0).key();
                }
            }
        }
        throw new AssertionError(FIRST + " was never half built at the end of a tick: her blocks came in one tick");
    }

    private static int blocksOf(ScenarioHarness harness, ShipKey ship) {
        return harness.world.blocks().occupiedBlockCountOf(harness.world.directory().resolve(ship).orElseThrow())
                .orElseThrow();
    }

    @Test
    @DisplayName("no staging tick commits more than 256 blocks, with an Endeavour and a Strake on each side")
    void noStagingTickCommitsAWholeHull() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 2);
        int most = 0;
        String where = "";
        int total = 0;
        while (rig.runtime.state() == MatchState.STAGING) {
            blocks = 0;
            rig.harness.step(null);
            total += blocks;
            if (blocks > most) {
                most = blocks;
                where = rig.runtime.run().flatMap(ScenarioRun::currentStep).map(ScenarioStep::label).orElse("?");
            }
        }
        assertEquals(MatchState.COUNTDOWN, rig.runtime.state(), rig.runtime.status().toString());
        assertEquals(2 * (EndeavourHull.blueprint().size() + StrakeHull.blueprint().size()), total,
                "every block of every ship is committed once");
        assertTrue(most <= MOST_BLOCKS_A_TICK, most + " blocks were committed in one tick (now at " + where
                + "); a staging tick may commit " + MOST_BLOCKS_A_TICK);
    }

    @Test
    @DisplayName("an Endeavour and a Strake built in steps are the ships a single commit builds")
    void theFinishedShipIsTheOneASingleCommitBuilds() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 2);
        rig.until(MatchState.COUNTDOWN, MatchDefinition.STAGING_WATCHDOG_TICKS);
        assertTrue(plans > 4, "four ships were built in " + plans + " plans, one a ship");

        for (String name : List.of(FIRST, "Strake A2")) {
            ScenarioHarness harness = new ScenarioHarness();
            ScenarioSystems systems = counted(harness);
            plans = 0;
            ScenarioShip atOnce = builtAtOnce(harness, systems, name);
            assertEquals(1, plans, "a scenario that does not ask for steps commits a hull in one plan");
            ScenarioShip inSteps = rig.runtime.run().orElseThrow().context().ship(name);
            assertEquals(String.join("\n", described(harness, atOnce)),
                    String.join("\n", described(rig.harness, inSteps)), name);
        }
    }

    /** The same hull by the same steps, in a scenario that does not ask for its blocks to be spread. */
    private static ScenarioShip builtAtOnce(ScenarioHarness harness, ScenarioSystems systems, String name) {
        ScenarioDefinition definition = new ScenarioDefinition() {
            @Override
            public String id() {
                return "at-once";
            }

            @Override
            public String title() {
                return "At once";
            }

            @Override
            public String summary() {
                return "one hull in one commit";
            }

            @Override
            public ArenaPlan arena() {
                return new ArenaPlan(-60, 60, -80, 80, 60);
            }

            @Override
            public boolean guardsArena() {
                return false;
            }

            @Override
            public List<ScenarioStep> script(ScenarioRun run) {
                List<ScenarioStep> steps = new ArrayList<>();
                steps.add(ScenarioBuild.fixedArena(FakeShipWorld.OVERWORLD,
                        new BlockCell(0, FakeScenarioStage.SURFACE_Y + 60, 0), arena(), List.of()));
                CrewedShip ship = new CrewedShip(name);
                steps.addAll(name.startsWith("Strake")
                        ? SandboxScenario.strake(ship, "", 0, 0, BlockFacing.SOUTH, false)
                        : SandboxScenario.endeavour(ship, "", 0, 0, BlockFacing.SOUTH, false));
                return steps;
            }
        };
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(definition), systems,
                new FakeScenarioStage(harness.world));
        harness.step(null);
        manager.start(definition.id(), new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 60, 0.5), 0f,
                Optional.empty(), OptionalInt.empty()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 3_000, () -> run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure());
        return run.context().ship(name);
    }

    /** Everything a crew finds aboard her, one line each, in cells from her hull's origin. */
    private static List<String> described(ScenarioHarness harness, ScenarioShip ship) {
        for (int tick = 0; tick < 100; tick++) {
            harness.step(null);
        }
        List<String> lines = new ArrayList<>();
        ShipHandle handle = harness.world.directory().resolve(ship.key()).orElseThrow();
        BlockRegion extent = harness.world.blocks().extentOf(handle).orElseThrow();
        for (int y = extent.min().y(); y <= extent.max().y(); y++) {
            BlockRegion slice = BlockRegion.between(new BlockCell(extent.min().x(), y, extent.min().z()),
                    new BlockCell(extent.max().x(), y, extent.max().z()));
            for (BlockSample sample : harness.world.blocks().sampleRegion(handle, slice).orElseThrow()) {
                if (sample.solid()) {
                    lines.add("block " + from(ship, sample.cell()) + " " + sample.type() + " " + sample.facing());
                }
            }
        }
        for (ComponentRecord component : harness.registry.recordsOf(ship.key())) {
            lines.add("component " + component.typeId() + " " + from(ship, component.placement().cell()) + " "
                    + component.placement().forward() + " " + component.health() + " " + component.grade() + " "
                    + component.operatingState());
        }
        harness.stations.stationsOf(ship.key()).forEach(station -> lines.add("console " + station.role() + " "
                + from(ship, station.cell()) + " " + station.sharing()));
        harness.roomNames.namesOf(ship.key()).forEach((cell, room) -> lines.add("room " + from(ship, cell) + " "
                + room));
        harness.gas.statuses(ship.key()).values().forEach(room -> lines.add(String.format(Locale.ROOT,
                "air in %d cells: %.0f kPa, %.2f oxygen, breached %s", room.volumeCells(),
                room.pressurePascals() / 1_000, room.oxygenFraction(), room.breached())));
        new ScenarioReadouts(harness.systems).shields(ship.key()).orElseThrow().regionList().forEach(face ->
                lines.add("shield " + face.region() + " " + face.emitters().size() + " emitters, " + face.capacity()));
        lines.sort(null);
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("air in ")), "she has rooms");
        return lines;
    }

    private static String from(ScenarioShip ship, BlockCell cell) {
        BlockCell origin = ship.hullOrigin();
        return (cell.x() - origin.x()) + "," + (cell.y() - origin.y()) + "," + (cell.z() - origin.z());
    }

    @Test
    @DisplayName("a half-built ship is held still with her air held back, and is let go once she is whole")
    void sheIsHeldStillUntilSheIsWhole() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 1);
        ShipKey first = untilHalfBuilt(rig);
        assertTrue(rig.stage.heldStill().contains(first), "a half-built ship can tip and drift");
        assertTrue(rig.harness.gas.arriving(first), "a room closed later than her first air would be a vacuum");

        while (rig.runtime.run().orElseThrow().context().ships().size() < 2) {
            rig.harness.step(null);
        }
        assertFalse(rig.stage.heldStill().contains(first), "she is whole");
        assertFalse(rig.harness.gas.arriving(first), "she is whole");
        rig.until(MatchState.COUNTDOWN, MatchDefinition.STAGING_WATCHDOG_TICKS);
        assertTrue(rig.stage.heldStill().isEmpty(), rig.stage.heldStill().toString());
    }

    @Test
    @DisplayName("a match aborted while a ship is half built leaves nothing, and the next match stages")
    void anAbortHalfWayThroughAHullLeavesNothing() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 1);
        ShipKey first = untilHalfBuilt(rig);
        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertTrue(rig.runtime.lastProblems().isEmpty(), rig.runtime.lastProblems().toString());
        MatchRuntimeFaultTest.assertNothingLeft(rig);
        assertFalse(rig.harness.gas.arriving(first), "nothing is held for a ship that is gone");

        start(rig, 1);
        rig.until(MatchState.COUNTDOWN, MatchDefinition.STAGING_WATCHDOG_TICKS);
    }

    @Test
    @DisplayName("a server stopped or killed while a ship is half built leaves nothing for the next one")
    void aServerThatEndsHalfWayThroughAHullLeavesNothing() {
        for (boolean killed : new boolean[] {false, true}) {
            MatchRuntimeIntegrationTest.Rig dead = rig();
            start(dead, 1);
            untilHalfBuilt(dead);
            if (!killed) {
                dead.runtime.shutdown();
            }
            MatchRuntimeIntegrationTest.Rig boot = rig(dead.harness, dead.stage, dead.ledgerStore);
            for (int tick = 0; tick < 600 && boot.runtime.status().contains("Crash sweep: running"); tick++) {
                boot.harness.step(null);
            }
            boot.harness.step(null);
            assertEquals(0, boot.stage.liveShips(), "ships, killed " + killed);
            assertEquals(0, boot.stage.forcedChunks(), "forced chunks, killed " + killed);

            start(boot, 1);
            boot.until(MatchState.COUNTDOWN, MatchDefinition.STAGING_WATCHDOG_TICKS);
        }
    }

    @Test
    @DisplayName("while her shipyard is not loaded she waits, and then gets every block she was still missing")
    void sheWaitsForHerShipyardAndSkipsNoBlock() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 1);
        ShipKey first = untilHalfBuilt(rig);
        int before = blocksOf(rig.harness, first);
        rig.harness.world.markRegionNotResident(first, true);
        blocks = 0;
        for (int tick = 0; tick < 100; tick++) {
            rig.harness.step(null);
        }
        assertEquals(0, blocks, "nothing is committed to a region that is not loaded");
        assertEquals(MatchState.STAGING, rig.runtime.state());
        rig.harness.world.markRegionNotResident(first, false);
        assertEquals(before, blocksOf(rig.harness, first));

        rig.until(MatchState.COUNTDOWN, MatchDefinition.STAGING_WATCHDOG_TICKS);
        assertEveryBlockIsIn(rig);
    }

    private static void assertEveryBlockIsIn(MatchRuntimeIntegrationTest.Rig rig) {
        for (ScenarioShip ship : rig.runtime.run().orElseThrow().context().ships()) {
            ShipHandle handle = rig.harness.world.directory().resolve(ship.key()).orElseThrow();
            EndeavourHull.blueprint().blocks().forEach((cell, placed) -> assertEquals(placed.type(),
                    rig.harness.world.blocks().sample(handle, ship.local(cell)).orElseThrow().type(),
                    ship.name() + " at " + cell));
        }
    }

    @Test
    @DisplayName("a shipyard that never loads again fails the match by name instead of waiting for ever")
    void aShipyardThatNeverLoadsFailsTheMatch() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 1);
        rig.harness.world.markRegionNotResident(untilHalfBuilt(rig), true);
        rig.until(MatchState.RESETTING, MatchDefinition.STAGING_WATCHDOG_TICKS);
        String cause = rig.runtime.result().orElseThrow().cause();
        assertTrue(cause.contains("endeavour-a1-fit") && cause.contains("resident"), cause);
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        MatchRuntimeFaultTest.assertNothingLeft(rig);
    }

    @Test
    @DisplayName("a ship deleted before she is whole fails the match at once, by her name and not by her shipyard")
    void aShipDeletedWhileSheIsBuiltFailsTheMatchAtOnce() {
        for (String step : List.of("slot-a1-endeavour-turn", "endeavour-a1-fit", "half built",
                "endeavour-a1-discovered")) {
            for (boolean byAnOperator : new boolean[] {true, false}) {
                MatchRuntimeIntegrationTest.Rig rig = rig();
                start(rig, 1);
                ShipKey first = step.equals("half built") ? untilHalfBuilt(rig) : untilAt(rig, step);
                if (byAnOperator) {
                    rig.stage.deletedByAnOperator(first);
                } else {
                    rig.stage.deleteShip(rig.runtime.run().orElseThrow().context().ship(FIRST).ticket().orElseThrow());
                }
                String when = step + ", " + (byAnOperator ? "deleted by an operator" : "retired");
                int ticks = 0;
                while (rig.runtime.state() == MatchState.STAGING && ticks < MatchDefinition.STAGING_WATCHDOG_TICKS) {
                    rig.harness.step(null);
                    ticks++;
                }
                String cause = rig.runtime.result().orElseThrow().cause();
                assertTrue(cause.contains(FIRST + " was lost while she was being built"), when + ": " + cause);
                assertTrue(ticks <= 2, when + ": the match failed after " + ticks + " ticks");
                rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
                assertTrue(rig.runtime.lastProblems().isEmpty(), when + ": " + rig.runtime.lastProblems());
                MatchRuntimeFaultTest.assertNothingLeft(rig);
            }
        }
    }

    /** Steps a match until it is at a step of its first ship, and answers which ship she is. */
    private static ShipKey untilAt(MatchRuntimeIntegrationTest.Rig rig, String step) {
        for (int tick = 0; tick < 600 && rig.runtime.state() == MatchState.STAGING; tick++) {
            rig.harness.step(null);
            ScenarioRun run = rig.runtime.run().orElseThrow();
            if (run.currentStep().map(ScenarioStep::label).filter(step::equals).isPresent()) {
                return run.context().ship(FIRST).key();
            }
        }
        throw new AssertionError("no tick ended at " + step);
    }

    @Test
    @DisplayName("a half-built ship that only unloads is waited for, and gets the blocks she was still missing")
    void aShipThatOnlyUnloadsIsFinishedWhenSheIsBack() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 1);
        ShipKey first = untilHalfBuilt(rig);
        rig.harness.world.suspend(first);
        blocks = 0;
        for (int tick = 0; tick < 100; tick++) {
            rig.harness.step(null);
        }
        assertEquals(0, blocks, "nothing is committed to a ship that is not loaded");
        assertEquals(MatchState.STAGING, rig.runtime.state(), "an unloaded ship is not a lost one");
        rig.harness.world.reload(first);
        rig.until(MatchState.COUNTDOWN, MatchDefinition.STAGING_WATCHDOG_TICKS);
        assertEveryBlockIsIn(rig);
    }

    @Test
    @DisplayName("a half-built ship that never loads again fails the match, which says so and leaves her shipyard out")
    void aShipThatNeverLoadsAgainIsWhatTheMatchNames() {
        MatchRuntimeIntegrationTest.Rig rig = rig();
        start(rig, 1);
        rig.harness.world.suspend(untilHalfBuilt(rig));
        rig.until(MatchState.RESETTING, MatchDefinition.STAGING_WATCHDOG_TICKS);
        String cause = rig.runtime.result().orElseThrow().cause();
        assertTrue(cause.contains(FIRST + " is not loaded"), cause);
        assertFalse(cause.contains("shipyard"), cause);
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        MatchRuntimeFaultTest.assertNothingLeft(rig);
    }
}
