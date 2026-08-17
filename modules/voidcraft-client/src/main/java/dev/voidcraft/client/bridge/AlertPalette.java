package dev.voidcraft.client.bridge;

import java.util.Objects;

/**
 * Alert-level colours that honour {@link AccessibilityConfig#colorSafePalette()}.
 *
 * <p>Issue #19 shipped the alert levels as text plus a colour, and the colour half was a fixed
 * amber/orange/red ramp — the ramp a red-green colour-vision deficiency flattens exactly where it
 * matters most. The colour-safe variant swaps in Okabe–Ito hues whose relative luminance also
 * increases with severity, so the ramp survives when hue does not, the same reasoning
 * {@link ShieldImpactPalette} applies to impact severity.
 *
 * <p>Colour remains a second channel, never the only one: the console screens draw the alert level
 * as a word, and {@link AccessibilityConfig#textAlternatives()} defaults on.
 */
public final class AlertPalette {

    private static final int[] DEFAULT_RAMP = {0xFF60E080, 0xFFE0C040, 0xFFFF8030, 0xFFFF3030};
    private static final int[] SAFE_RAMP = {0xFF009E73, 0xFFF0E442, 0xFFE69F00, 0xFFD55E00};

    private AlertPalette() {
    }

    /**
     * The colour one alert level reads as for this viewer.
     *
     * @param levelOrdinal the {@code dev.voidcraft.model.bridge.AlertLevel} ordinal, clamped into
     *     range so a future level added ahead of this palette degrades to the most severe colour
     *     rather than throwing inside a render pass
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0xAARRGGBB} value
     */
    public static int levelArgb(int levelOrdinal, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        int[] ramp = config.colorSafePalette() ? SAFE_RAMP : DEFAULT_RAMP;
        int index = Math.max(0, Math.min(ramp.length - 1, levelOrdinal));
        return ramp[index];
    }

    /**
     * The most severe colour in this viewer's ramp.
     *
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0xAARRGGBB} value
     */
    public static int criticalArgb(AccessibilityConfig config) {
        return levelArgb(Integer.MAX_VALUE, config);
    }
}
