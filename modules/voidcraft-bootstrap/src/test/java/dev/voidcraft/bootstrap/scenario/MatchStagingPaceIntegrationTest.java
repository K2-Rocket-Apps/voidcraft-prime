package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.bootstrap.match.ServerTickCost;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private final Map<ShipKey, Integer> blocks = new HashMap<>();

    @Test
    @DisplayName("in the tick after a long one no step begins and no block goes in")
    void stagingRestsAfterALongTick() {
        rig.start(OptionalInt.empty());
        boolean afterALongOne = false;
        int rested = 0;
        while (rig.runtime.state() == MatchState.STAGING) {
            String waitedFor = step();
            int placed = placed();
            List<String> entered = rig.runtime.run().orElseThrow().enteredLastTick();
            boolean worked = placed > 0 || !entered.isEmpty();
            if (afterALongOne) {
                assertEquals(List.of(), entered, "entered in the tick after a long one, waiting for " + waitedFor);
                assertEquals(0, placed, "blocks placed in the tick after a long one, waiting for " + waitedFor);
                rested++;
            }
            afterALongOne = worked;
            rig.runtime.recordWholeTick(worked ? LONG : QUICK);
        }
        assertEquals(MatchState.COUNTDOWN, rig.runtime.state(), rig.runtime.status().toString());
        assertTrue(rested > 20, "staging rested " + rested + " ticks");
    }

    @Test
    @DisplayName("a server whose every tick is long still stages a match, with no rest longer than four ticks")
    void aServerThatIsAlwaysSlowStillStages() {
        rig.start(OptionalInt.empty());
        ScenarioRun run = rig.runtime.run().orElseThrow();
        int idle = 0;
        int ticks = 0;
        while (rig.runtime.state() == MatchState.STAGING) {
            String waitedFor = step();
            boolean worked = placed() > 0 || !run.enteredLastTick().isEmpty();
            // Steps that wait for something of the world's own look again only between rests, so they take more.
            idle = worked ? 0 : idle + 1;
            assertTrue(idle <= 60, "nothing has happened for " + idle + " ticks, waiting for " + waitedFor);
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

    /** Runs a tick, and answers the step staging waits for after it. */
    private String step() {
        rig.harness.step(null);
        return rig.runtime.run().flatMap(ScenarioRun::currentStep).map(ScenarioStep::label).orElse("nothing");
    }

    /** @return the blocks that went into the match's ships since this was last asked */
    private int placed() {
        int placed = 0;
        for (ScenarioShip ship : rig.runtime.run().orElseThrow().context().ships()) {
            var handle = rig.harness.world.directory().resolve(ship.key());
            if (handle.isAvailable()) {
                int stands = rig.harness.world.blocks().occupiedBlockCountOf(handle.orElseThrow()).orElseThrow();
                placed += stands - blocks.getOrDefault(ship.key(), 49);
                blocks.put(ship.key(), stands);
            }
        }
        return placed;
    }
}
