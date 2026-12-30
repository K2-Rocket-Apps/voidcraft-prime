package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.ChaseBerths;
import org.junit.jupiter.api.Test;

/** The Warp camera only watches, so a pilot who has broken into her bubble has to be told that the Helm answers again. */
class WarpHelmPromptTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long TEAR = 40 * SECOND;
    private static final long LED = ChaseBerths.LED_TICKS * SECOND / 20;

    private final WarpHelmPrompt prompt = new WarpHelmPrompt();

    @Test
    void nothingIsSaidOfTheHelmWithoutABreakIn() {
        assertFalse(prompt.free(TEAR));
        assertFalse(prompt.news(TEAR));
    }

    @Test
    void itIsNotHersWhileTheSlipstreamStillLeadsHer() {
        prompt.torn(TEAR);
        assertFalse(prompt.free(TEAR + LED - 1));
        assertFalse(prompt.news(TEAR + LED - 1));
    }

    @Test
    void itIsSaidOnceSheIsLetGoAndForLongEnoughToRead() {
        prompt.torn(TEAR);
        long free = TEAR + LED + WarpHelmPrompt.SETTLES;
        assertFalse(prompt.free(free - 1));
        assertTrue(prompt.free(free));
        assertTrue(prompt.news(free));
        assertTrue(prompt.news(free + WarpHelmPrompt.READ - 1));
        assertFalse(prompt.news(free + WarpHelmPrompt.READ));
        assertTrue(prompt.free(free + 600 * SECOND));
    }

    @Test
    void itIsForgottenWhenTheTripIsOver() {
        prompt.torn(TEAR);
        prompt.over();
        assertFalse(prompt.free(TEAR + 100 * SECOND));
    }
}
