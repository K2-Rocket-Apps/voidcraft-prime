package dev.voidcraft.client.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.scenario.ScenarioCaption;
import org.junit.jupiter.api.Test;

/** What the picture shows of the scenario's words: the latest caption, until its time is up or the next comes. */
class ScenarioCaptionsTest {

    @Test
    void theChatIsHiddenOnlyWhileAScenarioSpeaksAndAWhileAfter() {
        ScenarioCaptions captions = new ScenarioCaptions();
        assertFalse(captions.speaks(5 * SECOND), "a warp without a scenario: the chat is shown");
        captions.accept(new ScenarioCaption("A", "", false, 40), 0);
        assertTrue(captions.speaks(SECOND));
        assertTrue(captions.speaks(11 * SECOND), "her words are in the chat too, for ten seconds");
        assertFalse(captions.speaks(12 * SECOND + 1));
        captions.accept(new ScenarioCaption("B", "", false, 40), 20 * SECOND);
        captions.clear();
        assertFalse(captions.speaks(20 * SECOND));
    }

    private static final long SECOND = 1_000_000_000L;

    @Test
    void theLatestCaptionIsShownUntilItsTimeIsUp() {
        ScenarioCaptions captions = new ScenarioCaptions();
        assertTrue(captions.current(0).isEmpty());
        ScenarioCaption closing = new ScenarioCaption("VESSEL CLOSING IN", "Contact in 17 s", true, 60);
        captions.accept(closing, 10 * SECOND);
        ScenarioCaptions.Shown shown = captions.current(11 * SECOND).orElseThrow();
        assertEquals(closing, shown.caption());
        assertEquals(1.0, shown.ageSeconds(), 1e-9);
        assertEquals(2.0, shown.leftSeconds(), 1e-9);
        assertEquals(1, shown.sequence());
        assertTrue(captions.current(13 * SECOND - 1).isPresent());
        assertTrue(captions.current(13 * SECOND).isEmpty(), "60 ticks is 3 s");
    }

    @Test
    void theNextCaptionTakesItsPlaceAndAClearTakesItAway() {
        ScenarioCaptions captions = new ScenarioCaptions();
        captions.accept(new ScenarioCaption("Setting up", "Building the Kestrel", false, 1_200), 0);
        ScenarioCaption next = new ScenarioCaption("You go after her", "", false, 160);
        captions.accept(next, 2 * SECOND);
        assertEquals(next, captions.current(2 * SECOND).orElseThrow().caption());
        assertEquals(2, captions.current(2 * SECOND).orElseThrow().sequence());
        captions.accept(ScenarioCaption.CLEAR, 3 * SECOND);
        assertTrue(captions.current(3 * SECOND).isEmpty());
        captions.accept(next, 4 * SECOND);
        captions.clear();
        assertTrue(captions.current(4 * SECOND).isEmpty(), "a disconnect forgets it");
    }
}
