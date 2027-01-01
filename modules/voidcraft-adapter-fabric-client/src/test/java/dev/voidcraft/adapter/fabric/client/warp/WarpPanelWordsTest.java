package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** What the warp panel says of her checks and her factor: never a count of nothing, never a host's top as her own. */
class WarpPanelWordsTest {

    @Test
    void withNothingToCheckItDoesNotCountNothing() {
        assertEquals("voidcraft.warp.panel.checks.none", WarpPanelWords.checks(0, 0, false));
        assertEquals("voidcraft.warp.panel.checks.good", WarpPanelWords.checks(9, 0, false));
        assertEquals("voidcraft.warp.panel.checks.bad", WarpPanelWords.checks(7, 2, false));
    }

    @Test
    void inAnothersBubbleItSaysWhoseDriveCarriesHer() {
        assertEquals("voidcraft.warp.panel.checks.riding", WarpPanelWords.checks(0, 0, true));
        assertEquals("voidcraft.warp.panel.checks.bad", WarpPanelWords.checks(0, 1, true),
                "what stops her comes first");
        assertEquals("voidcraft.warp.panel.factor.riding", WarpPanelWords.best(true));
        assertEquals("voidcraft.warp.panel.factor.top", WarpPanelWords.best(false));
    }
}
