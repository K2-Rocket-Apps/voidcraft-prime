package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #148's console palette: every state resolves to a colour, the states that are really a
 * severity build on {@link AlertPalette} rather than a second ramp, and every state has a distinct
 * colour-safe cue.
 */
class ConsolePaletteTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final AccessibilityConfig SAFE = new AccessibilityConfig(false, false, false, 1.0, true, true);

    @Test
    @DisplayName("every state resolves to a colour in both palettes")
    void everyStateHasAColour() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULTS, SAFE}) {
            for (ConsoleState state : ConsoleState.values()) {
                // Must not throw; 0 alpha would render invisible, which no console state should.
                int argb = ConsolePalette.stateArgb(state, config);
                assertTrue(((argb >>> 24) & 0xFF) > 0, state + " must not be fully transparent");
            }
        }
    }

    @Test
    @DisplayName("severity states are drawn from AlertPalette's own ramp, not a second one")
    void severityStatesBuildOnAlertPalette() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULTS, SAFE}) {
            assertEquals(AlertPalette.levelArgb(0, config), ConsolePalette.stateArgb(ConsoleState.NORMAL, config));
            assertEquals(AlertPalette.levelArgb(0, config), ConsolePalette.stateArgb(ConsoleState.FRIENDLY, config));
            assertEquals(AlertPalette.levelArgb(1, config),
                    ConsolePalette.stateArgb(ConsoleState.UNKNOWN_AFFILIATION, config));
            assertEquals(AlertPalette.levelArgb(2, config), ConsolePalette.stateArgb(ConsoleState.WARNING, config));
            assertEquals(AlertPalette.levelArgb(3, config), ConsolePalette.stateArgb(ConsoleState.CRITICAL, config));
            assertEquals(AlertPalette.levelArgb(3, config), ConsolePalette.stateArgb(ConsoleState.HOSTILE, config));
        }
    }

    @Test
    @DisplayName("the non-severity states still change under the colour-safe preference")
    void nonSeverityStatesHonourColourSafe() {
        for (ConsoleState state : new ConsoleState[] {
            ConsoleState.SELECTED, ConsoleState.LOCKED,
        }) {
            assertNotEquals(ConsolePalette.stateArgb(state, DEFAULTS), ConsolePalette.stateArgb(state, SAFE),
                    state + " must not reuse the default colour on the colour-safe path");
        }
    }

    @Test
    @DisplayName("every state has a distinct, non-blank colour-safe cue key")
    void everyStateHasADistinctCue() {
        Set<String> keys = new HashSet<>();
        for (ConsoleState state : ConsoleState.values()) {
            String key = ConsolePalette.cueKey(state);
            assertNotNull(key);
            assertTrue(key.startsWith("voidcraft.console.state."), key);
            assertTrue(keys.add(key), "cue key repeats for " + state + ": " + key);
        }
    }

    @Test
    @DisplayName("every typography role resolves to a colour")
    void everyTypographyRoleHasAColour() {
        for (ConsoleTypography role : ConsoleTypography.values()) {
            int argb = ConsolePalette.textArgb(role);
            assertTrue(((argb >>> 24) & 0xFF) > 0, role + " must not be fully transparent");
        }
        assertTrue(ConsoleTypography.HEADING.emphasized());
        assertEquals(ConsolePalette.TEXT_PRIMARY, ConsolePalette.textArgb(ConsoleTypography.VALUE));
        assertEquals(ConsolePalette.TEXT_INFO, ConsolePalette.textArgb(ConsoleTypography.LABEL));
        assertEquals(ConsolePalette.TEXT_UNIT, ConsolePalette.textArgb(ConsoleTypography.UNIT));
    }
}
