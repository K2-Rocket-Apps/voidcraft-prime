package dev.voidcraft.client.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.presentation.VisualPalette.VisualRole;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #139: colour-safe presentation keeps every semantic role distinct, and text still names it. */
class VisualPaletteTest {

    private static final AccessibilityConfig DEFAULT = AccessibilityConfig.defaults();
    private static final AccessibilityConfig SAFE =
            new AccessibilityConfig(false, false, false, 1.0, true, true);

    @Test
    @DisplayName("every role has an opaque colour in both palettes")
    void everyRoleIsOpaque() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULT, SAFE}) {
            for (VisualRole role : VisualRole.values()) {
                assertEquals(0xFF, VisualPalette.argb(role, config) >>> 24, role.name());
            }
        }
    }

    @Test
    @DisplayName("the colour-safe palette keeps power, coolant, danger, and neutral apart")
    void colourSafeRolesStayDistinct() {
        for (boolean safe : new boolean[] {false, true}) {
            Set<Integer> colours = new HashSet<>();
            for (VisualRole role : VisualRole.values()) {
                int colour = VisualPalette.argb(role, safe);
                assertTrue(colours.add(colour), role + " collides in safe=" + safe);
            }
            double power = luminance(VisualPalette.argb(VisualRole.POWER, safe));
            double danger = luminance(VisualPalette.argb(VisualRole.DANGER, safe));
            double coolant = luminance(VisualPalette.argb(VisualRole.COOLANT, safe));
            double neutral = luminance(VisualPalette.argb(VisualRole.NEUTRAL, safe));
            assertTrue(Math.abs(power - danger) > 0.08, "power/danger gap " + Math.abs(power - danger));
            assertTrue(Math.abs(coolant - danger) > 0.05, "coolant/danger gap " + Math.abs(coolant - danger));
            assertTrue(Math.abs(neutral - power) > 0.05, "neutral/power gap " + Math.abs(neutral - power));
        }
    }

    @Test
    @DisplayName("text alternatives name every role without using the colour")
    void textAlternativesStayComplete() {
        Set<String> labels = new HashSet<>();
        for (VisualRole role : VisualRole.values()) {
            String label = VisualPalette.label(role);
            assertNotEquals("", label.trim());
            assertTrue(labels.add(label), label);
        }
        assertEquals(VisualRole.values().length, labels.size());
    }

    private static double luminance(int argb) {
        return 0.2126 * linear((argb >> 16) & 0xFF)
                + 0.7152 * linear((argb >> 8) & 0xFF)
                + 0.0722 * linear(argb & 0xFF);
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}
