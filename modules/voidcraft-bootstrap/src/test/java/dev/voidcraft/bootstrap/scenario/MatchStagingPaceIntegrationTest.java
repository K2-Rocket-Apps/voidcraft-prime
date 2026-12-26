package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.bootstrap.match.ServerTickCost;
import dev.voidcraft.model.power.ReactorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #473: the pieces of a match's staging keep out of each other's way. On a slow server the tick after a plate was
 * assembled was long for what it had to do with the new ship, and staging put its own next piece into it: 1,136 ms.
 */
class MatchStagingPaceIntegrationTest {

    private static final ServerTickCost QUICK = new ServerTickCost(20_000_000L, 10_000_000L, 0);
    private static final ServerTickCost LONG = new ServerTickCost(600_000_000L, 200_000_000L, 0);

    private final MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();

    @Test
    @DisplayName("no plate, turn or hull begins in the tick after a long one")
    void nothingBeginsInTheTickAfterALongOne() {
        rig.start(OptionalInt.empty());
        List<String> begun = new ArrayList<>();
        boolean afterALongOne = false;
        int longTicks = 0;
        while (rig.runtime.state() == MatchState.STAGING) {
            rig.harness.step(null);
            List<String> work = rig.runtime.run().orElseThrow().enteredLastTick().stream()
                    .filter(label -> label.matches(".*-(assemble|turn|fit)")).toList();
            assertTrue(work.isEmpty() || !afterALongOne, work + " began in the tick after a long one, after " + begun);
            begun.addAll(work);
            if (!work.isEmpty()) {
                // Each is long itself on a slow server, and so is the tick after a plate's, which finds a new ship.
                longTicks = work.get(0).endsWith("-assemble") ? 2 : 1;
            }
            afterALongOne = longTicks > 0;
            longTicks--;
            rig.runtime.recordWholeTick(afterALongOne ? LONG : QUICK);
        }
        assertEquals(MatchState.COUNTDOWN, rig.runtime.state(), rig.runtime.status().toString());
        assertEquals(6, begun.size(), begun.toString());
    }

    @Test
    @DisplayName("a server whose every tick is long still stages four ships, and no warp core overheats in its rests")
    void aServerThatIsAlwaysSlowStillStages() {
        rig.runtime.start(List.of(MatchRuntimeIntegrationTest.ALICE, MatchRuntimeIntegrationTest.BOB),
                OptionalInt.of(2), OptionalInt.empty(), "the console");
        ScenarioReadouts read = new ScenarioReadouts(rig.harness.systems);
        int ticks = 0;
        while (rig.runtime.state() == MatchState.STAGING) {
            String waitedFor = step();
            for (ScenarioShip ship : ships()) {
                read.reactors(ship.key()).values().forEach(core -> assertEquals(ReactorMode.RUNNING,
                        core.state().mode(), ship.name() + "'s core, waiting for " + waitedFor + ": " + core.state()));
            }
            rig.runtime.recordWholeTick(LONG);
            ticks++;
        }
        assertEquals(MatchState.COUNTDOWN, rig.runtime.state(), rig.runtime.status().toString());
        assertTrue(ticks < MatchDefinition.STAGING_WATCHDOG_TICKS / 4, "it took " + ticks + " ticks");
    }

    @Test
    @DisplayName("the spawns are got ready one at a time, once a tick, and forced only when they are")
    void theArenaComesInBeforeItIsForced() {
        rig.stage.readyAfter(10);
        rig.start(OptionalInt.empty());
        int asks = 0;
        while (rig.stage.forcedInBackground() == 0 || rig.stage.ready() < 2) {
            assertEquals(MatchState.STAGING, rig.runtime.state(), rig.runtime.status().toString());
            assertTrue(rig.stage.ready() > 0 || rig.stage.forcedInBackground() == 0,
                    "chunks were forced before their spawn was ready");
            rig.harness.step(null);
            assertTrue(rig.stage.asks() - asks <= 1, "asked " + (rig.stage.asks() - asks) + " times in one tick");
            asks = rig.stage.asks();
        }
        assertEquals(22, asks, "ten times and once more, for each of the two");
        rig.until(MatchState.COUNTDOWN, MatchDefinition.STAGING_WATCHDOG_TICKS);
    }

    @Test
    @DisplayName("a ship's shipyard is forced in a tick that neither finds her nor puts a block into her")
    void aShipyardIsForcedInATickOfItsOwn() {
        rig.start(OptionalInt.empty());
        List<List<String>> forcedIn = new ArrayList<>();
        while (rig.runtime.state() == MatchState.STAGING) {
            int forced = rig.stage.forcedInBackground();
            int ships = ships().size();
            int blocks = blocks();
            rig.harness.step(null);
            if (rig.stage.forcedInBackground() > forced && !ships().isEmpty()) {
                forcedIn.add(rig.runtime.run().orElseThrow().enteredLastTick());
                assertEquals(ships, ships().size(), "ships, in the tick that forced " + forcedIn);
                assertEquals(blocks, blocks(), "blocks, in the tick that forced " + forcedIn);
            }
            rig.runtime.recordWholeTick(QUICK);
        }
        assertEquals(MatchState.COUNTDOWN, rig.runtime.state(), rig.runtime.status().toString());
        assertEquals(List.of(List.of("endeavour-a1-fit"), List.of("endeavour-b1-fit")), forcedIn);
    }

    private List<ScenarioShip> ships() {
        return rig.runtime.run().orElseThrow().context().ships();
    }

    /** @return how many blocks all of the match's ships have */
    private int blocks() {
        return ships().stream().mapToInt(ship -> rig.harness.world.blocks()
                .occupiedBlockCountOf(rig.harness.world.directory().resolve(ship.key()).orElseThrow())
                .orElseThrow()).sum();
    }

    /** Runs a tick, and answers the step staging waits for after it. */
    private String step() {
        rig.harness.step(null);
        return rig.runtime.run().flatMap(ScenarioRun::currentStep).map(ScenarioStep::label).orElse("nothing");
    }
}
