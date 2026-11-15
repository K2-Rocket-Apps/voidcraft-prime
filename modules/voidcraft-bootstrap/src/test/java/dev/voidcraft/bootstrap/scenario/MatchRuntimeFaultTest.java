package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchResult;
import dev.voidcraft.bootstrap.match.MatchRuntime;
import dev.voidcraft.bootstrap.match.MatchState;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * Issue #313's fault isolation: a staging step that throws, one that stalls past its own watchdog, a staging that
 * outlives the match's watchdog, and an exception in the runtime's own live tick each move the match to RESETTING
 * with the cause logged and reach IDLE with nothing left; the server tick never sees the exception, and the next
 * match starts.
 */
class MatchRuntimeFaultTest {

    /** The standard staging with one step added once the arena is taken. */
    private static MatchRuntime.Staging withStep(ScenarioStep injected) {
        return (run, definition, arena, slots) -> {
            List<ScenarioStep> steps = new ArrayList<>(MatchRuntime.STANDARD_STAGING.steps(run, definition, arena,
                    slots));
            steps.add(1, injected);
            return steps;
        };
    }

    private static MatchRuntimeIntegrationTest.Rig rig(ScenarioStep injected, int stagingWatchdog) {
        return new MatchRuntimeIntegrationTest.Rig(withStep(injected), n -> MatchDefinition.alphaFleetBattle(n)
                .withPacing(MatchRuntimeIntegrationTest.COUNTDOWN, MatchRuntimeIntegrationTest.RESULTS)
                .withStagingWatchdogTicks(stagingWatchdog));
    }

    @Test
    void aStepThatThrowsResetsTheMatch() {
        MatchRuntimeIntegrationTest.Rig rig = rig(ScenarioStep.act(ScenarioLifecycle.SETUP, "injected-throw",
                "throw", run -> {
                    throw new IllegalStateException("injected fault");
                }), MatchDefinition.STAGING_WATCHDOG_TICKS);
        rig.start(OptionalInt.empty());
        rig.until(MatchState.RESETTING, 400);
        MatchResult failed = rig.runtime.result().orElseThrow();
        assertEquals(MatchResult.Kind.FAILED, failed.kind());
        assertTrue(failed.cause().contains("injected-throw") && failed.cause().contains("injected fault"),
                failed.cause());
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertNothingLeft(rig);
        assertTrue(rig.runtime.last().contains("FAILED"), rig.runtime.last());
        nextMatchStarts(rig);
    }

    @Test
    void aStepThatStallsPastItsWatchdogResetsTheMatch() {
        MatchRuntimeIntegrationTest.Rig rig = rig(ScenarioStep.await(ScenarioLifecycle.SETUP, "injected-stall",
                "something that never happens", 60, run -> false, run -> "it never will"),
                MatchDefinition.STAGING_WATCHDOG_TICKS);
        rig.start(OptionalInt.empty());
        rig.until(MatchState.RESETTING, 600);
        String cause = rig.runtime.result().orElseThrow().cause();
        assertTrue(cause.contains("injected-stall") && cause.contains("timed out after 60 ticks"), cause);
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertNothingLeft(rig);
        nextMatchStarts(rig);
    }

    @Test
    void aStagingThatOutlivesTheMatchWatchdogResetsTheMatch() {
        MatchRuntimeIntegrationTest.Rig rig = rig(ScenarioStep.await(ScenarioLifecycle.SETUP, "injected-slow",
                "something slow", ScenarioStep.MAX_TIMEOUT_TICKS, run -> false, run -> "still slow"), 300);
        rig.start(OptionalInt.empty());
        rig.until(MatchState.RESETTING, 400);
        String cause = rig.runtime.result().orElseThrow().cause();
        assertTrue(cause.contains("staging stalled") && cause.contains("injected-slow"), cause);
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertNothingLeft(rig);
    }

    @Test
    void anExceptionInTheLiveTickResetsTheMatchAndTheServerKeepsTicking() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 6_000);
        List<CrewSeat> seats = rig.seats();
        rig.people.failNextOnline(new IllegalStateException("injected participant fault"));
        rig.harness.step(null);
        assertEquals(MatchState.RESETTING, rig.runtime.state(), rig.runtime.status().toString());
        assertEquals(1, rig.runtime.faults());
        String cause = rig.runtime.result().orElseThrow().cause();
        assertTrue(cause.contains("fault in LIVE") && cause.contains("injected participant fault"), cause);
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        MatchRuntimeIntegrationTest.assertNothingLeft(rig, seats);
        // The server ticks on.
        rig.harness.runUntil(null, 20, () -> false);
        nextMatchStarts(rig);
    }

    /** A ship lost before the match goes live fails it with a plain cause, not a caught exception. */
    @Test
    void aShipLostDuringTheCountdownResetsTheMatch() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        rig.start(OptionalInt.empty());
        rig.until(MatchState.COUNTDOWN, 6_000);
        rig.stage.deleteShip(rig.runtime.run().orElseThrow().context().ship("Endeavour B1").ticket().orElseThrow());
        rig.until(MatchState.RESETTING, 10);
        String cause = rig.runtime.result().orElseThrow().cause();
        assertTrue(cause.contains("Endeavour B1 was lost before the match went live"), cause);
        assertEquals(0, rig.runtime.faults(), "a plain failure, not an exception");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertNothingLeft(rig);
    }

    static void assertNothingLeft(MatchRuntimeIntegrationTest.Rig rig) {
        assertEquals(0, rig.stage.forcedChunks(), "force-loads");
        assertEquals(0, rig.stage.padsStanding(), "pads");
        assertEquals(0, rig.stage.liveShips(), "ships");
        assertEquals(0, rig.harness.roster.size(), "enlisted crew");
        assertEquals(0, rig.harness.protection.scoped().size(), "scoped damage claims");
        assertEquals(0, rig.harness.sides.ships(), "match sides (Issue #314)");
        assertEquals(0, rig.harness.sides.crew(), "match crew (Issue #314)");
        assertEquals(0, rig.harness.scenarioDamage.size(), "damage watches");
        assertEquals(0, rig.people.holding(), "held game modes");
        assertEquals(0, rig.harness.world.directory().activeShips().size(), "ships in the directory");
    }

    private static void nextMatchStarts(MatchRuntimeIntegrationTest.Rig rig) {
        List<String> lines = rig.start(OptionalInt.empty());
        assertTrue(lines.get(0).contains("is STAGING"), lines.toString());
        assertEquals(MatchState.STAGING, rig.runtime.state());
        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertNothingLeft(rig);
    }
}
