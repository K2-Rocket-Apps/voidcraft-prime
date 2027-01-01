package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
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

    @Test
    void everyOneOfThemIsInTheLanguageFile() throws IOException {
        String words;
        try (InputStream file = getClass().getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            words = new String(file.readAllBytes(), StandardCharsets.UTF_8);
        }
        for (String key : List.of(WarpPanelWords.checks(0, 0, false), WarpPanelWords.checks(9, 0, false),
                WarpPanelWords.checks(7, 2, false), WarpPanelWords.checks(0, 0, true), WarpPanelWords.best(true),
                WarpPanelWords.best(false))) {
            assertTrue(words.contains("\"" + key + "\""), key);
        }
    }
}
