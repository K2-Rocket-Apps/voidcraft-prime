package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.scenario.ScenarioCaption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Two lines told in one tick must not take each other's place (exacthull's leftovers: chase-fly's "You flew out of
 * her bubble" then the last words, "You're in her bubble" then the Helm's words, the chasers' names after BREACHED).
 * The more important is read first; the other joins its second line, or follows it once it has been read.
 */
class CaptionQueueTest {

    private static final String FLEW_OUT = "You flew out of her bubble and dropped out of warp alone.";

    /** Every caption shown over the ticks, in order, with the tick it was shown on. */
    private static List<String> shown(CaptionQueue queue, long from, long to, boolean lastAtEnd) {
        List<String> out = new ArrayList<>();
        for (long tick = from; tick <= to; tick++) {
            Optional<ScenarioCaption> now = queue.due(tick, lastAtEnd && tick == to);
            long at = tick;
            now.ifPresent(c -> out.add(at + ": " + c.title() + " | " + c.line()));
        }
        return out;
    }

    @Test
    void theLastWordsAreReadFirstAndTheReasonJoinsTheirSecondLine() {
        CaptionQueue queue = new CaptionQueue(ChaseStaging::importance);
        queue.tell(FLEW_OUT, ChaseStaging.BEAT_HOLD_TICKS, 500);
        queue.tell(ChaseScenario.OVER, ChaseStaging.END_HOLD_TICKS, 500);
        Optional<ScenarioCaption> last = queue.due(500, true);
        assertTrue(last.isPresent(), "the chase's last tick shows its words at once");
        assertEquals("The chase is over", last.get().title());
        assertTrue(last.get().line().contains(FLEW_OUT), last.get().line());
        assertEquals(ChaseStaging.END_HOLD_TICKS, last.get().holdTicks());
        assertFalse(queue.pending());
    }

    @Test
    void twoLinesOfOneTickAreBothReadAndNeitherReplacesTheOther() {
        CaptionQueue queue = new CaptionQueue(ChaseStaging::importance);
        String in = "You're in her bubble. The " + ChaseScenario.QUARRY + " is right there.";
        String helm = ChaseScenario.Fly.INSIDE;
        queue.tell(in, ChaseStaging.BEAT_HOLD_TICKS, 100);
        queue.tell(helm, ChaseStaging.BEAT_HOLD_TICKS, 100);
        List<String> seen = shown(queue, 100, 400, false);
        String all = String.join("\n", seen);
        assertTrue(all.contains("You're in her bubble"), all);
        assertTrue(all.contains(helm.substring(0, 40)), all);
        assertTrue(seen.get(0).startsWith("101: "), "shown on the next tick, once the tick's lines are all told: "
                + all);
    }

    @Test
    void aLineTooLongToJoinFollowsOnceTheFirstHasBeenRead() {
        CaptionQueue queue = new CaptionQueue(ChaseStaging::importance);
        String warning = "WARP BUBBLE BREACHED. Vessel in your bubble.";
        String names = "The USS Resolution, " + "the USS Endeavour, ".repeat(8) + "and the USS Strake are in.";
        queue.tell(names, ChaseStaging.BEAT_HOLD_TICKS, 10);
        queue.tell(warning, ChaseStaging.BEAT_HOLD_TICKS, 10);
        List<String> seen = shown(queue, 10, 300, false);
        assertEquals(2, seen.size(), String.join("\n", seen));
        assertTrue(seen.get(0).startsWith("11: WARP BUBBLE BREACHED"), "the warning is read first: " + seen);
        assertTrue(seen.get(1).startsWith((11 + CaptionQueue.READ_TICKS) + ": The USS Resolution"),
                "the names follow once it has been read: " + seen);
    }

    @Test
    void aLineAloneIsShownAsItAlwaysWas() {
        CaptionQueue queue = new CaptionQueue(ChaseStaging::importance);
        queue.tell(FLEW_OUT, ChaseStaging.BEAT_HOLD_TICKS, 7);
        assertEquals(Optional.empty(), queue.due(7, false));
        assertEquals(Optional.of(ChaseStaging.caption(FLEW_OUT, ChaseStaging.BEAT_HOLD_TICKS)), queue.due(8, false));
        assertEquals(Optional.empty(), queue.due(9, false));
    }
}
