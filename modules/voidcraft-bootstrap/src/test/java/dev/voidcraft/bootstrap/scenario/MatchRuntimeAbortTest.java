package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchResult;
import dev.voidcraft.bootstrap.match.MatchState;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** Issue #313: {@code /vcmatch abort} from every state reaches IDLE with nothing left. */
class MatchRuntimeAbortTest {

    @Test
    void abortWhileIdleChangesNothing() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        assertEquals(List.of("no match to abort; the runtime is IDLE"), rig.runtime.abort("the test"));
        assertEquals(MatchState.IDLE, rig.runtime.state());
    }

    @Test
    void abortWhileStaging() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        rig.start(OptionalInt.empty());
        // Part-built: the survey done and the first ship being assembled.
        rig.harness.runUntil(null, 400, () -> rig.runtime.run().orElseThrow().context().site().isPresent()
                && !rig.runtime.run().orElseThrow().context().ships().isEmpty());
        assertEquals(MatchState.STAGING, rig.runtime.state());
        abortsToIdle(rig, MatchState.STAGING);
    }

    @Test
    void abortWhileCountingDown() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        rig.start(OptionalInt.empty());
        rig.until(MatchState.COUNTDOWN, 6_000);
        abortsToIdle(rig, MatchState.COUNTDOWN);
    }

    @Test
    void abortWhileLiveThenWhileEndedThenWhileResetting() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 6_000);
        abortsToIdle(rig, MatchState.LIVE);

        rig.start(OptionalInt.of(10));
        rig.until(MatchState.ENDED, 6_000 + 10 * 20 + MatchRuntimeIntegrationTest.COUNTDOWN);
        assertEquals(MatchResult.Kind.DRAW, rig.runtime.result().orElseThrow().kind());
        abortsToIdle(rig, MatchState.ENDED);

        // RESETTING: the tick the reset deleted the ships, before the directory has retired them.
        rig.start(OptionalInt.of(10));
        rig.until(MatchState.RESETTING, 6_000 + 10 * 20 + MatchRuntimeIntegrationTest.COUNTDOWN
                + MatchRuntimeIntegrationTest.RESULTS);
        List<String> lines = rig.runtime.abort("the test");
        assertTrue(lines.get(0).contains("was RESETTING; aborted to IDLE"), lines.toString());
        assertEquals(MatchState.IDLE, rig.runtime.state(), "abort while resetting is IDLE at once");
        rig.harness.runUntil(null, 5, () -> false);
        MatchRuntimeFaultTest.assertNothingLeft(rig);
    }

    private static void abortsToIdle(MatchRuntimeIntegrationTest.Rig rig, MatchState from) {
        List<CrewSeat> seats = rig.seats();
        List<String> lines = rig.runtime.abort("the test");
        assertTrue(lines.get(0).contains("aborted from " + from), lines.toString());
        assertEquals(MatchState.RESETTING, rig.runtime.state());
        if (from != MatchState.ENDED) {
            assertEquals(MatchResult.Kind.ABORTED, rig.runtime.result().orElseThrow().kind());
        }
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertTrue(rig.runtime.lastProblems().isEmpty(), rig.runtime.lastProblems().toString());
        MatchRuntimeFaultTest.assertNothingLeft(rig);
        for (CrewSeat seat : seats) {
            assertTrue(!rig.harness.stationGateway.sessionInContext(seat.session()), "seat " + seat + " still open");
        }
    }
}
