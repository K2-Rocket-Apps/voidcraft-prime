package dev.voidcraft.client.bridge;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import java.util.Objects;

/**
 * The colour half of shield impact feedback, and the first real consumer of
 * {@link AccessibilityConfig#colorSafePalette()}.
 *
 * <p>Issue #22's accessibility criterion names five channels — shake, flash, colour, volume, and
 * text status. Four of them shipped with {@link ShieldImpactPresentation}; colour did not, because
 * nothing rendered a colour yet. This is that path.
 *
 * <p>Two palettes, and the difference is not cosmetic. The default ramp runs blue → amber → orange
 * → red, which is the convention players expect and which a red-green colour-vision deficiency
 * collapses at exactly the end that matters: amber, orange, and red are the three most urgent
 * steps and the three hardest to tell apart. The colour-safe ramp is drawn from the Okabe–Ito
 * qualitative set, chosen so consecutive severities differ in hue <i>and</i> in relative luminance
 * — sky blue, yellow, orange, vermillion — so the ramp still reads as a ramp when hue alone does
 * not separate it.
 *
 * <p>Colour is never the only channel either way: {@link ShieldImpactPresentation#statusKey} always
 * returns a text status for every severity, matching {@link AccessibilityConfig#textAlternatives()}'s
 * "never colour alone" default.
 */
public final class ShieldImpactPalette {

    private static final int NONE_DEFAULT = 0x6E8FA6;
    private static final int WEAK_DEFAULT = 0x4FC3F7;
    private static final int HEAVY_DEFAULT = 0xFFB300;
    private static final int OVERLOAD_DEFAULT = 0xFF5722;
    private static final int COLLAPSE_DEFAULT = 0xFF1744;

    // Okabe & Ito, "Color Universal Design" qualitative set.
    private static final int NONE_SAFE = 0x0072B2;
    private static final int WEAK_SAFE = 0x56B4E9;
    private static final int HEAVY_SAFE = 0xF0E442;
    private static final int OVERLOAD_SAFE = 0xE69F00;
    private static final int COLLAPSE_SAFE = 0xD55E00;

    private static final int MIN_ALPHA = 0x18;

    /** How far the impact core's colour is pulled toward white, so it reads as hot. */
    private static final double CORE_WHITENING = 0.6;

    private ShieldImpactPalette() {
    }

    /**
     * The opaque RGB a severity reads as for this viewer.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0x00RRGGBB} value
     */
    public static int rgb(ShieldImpactSeverity severity, AccessibilityConfig config) {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(config, "config");
        if (config.colorSafePalette()) {
            return switch (severity) {
                case NONE -> NONE_SAFE;
                case WEAK -> WEAK_SAFE;
                case HEAVY -> HEAVY_SAFE;
                case OVERLOAD -> OVERLOAD_SAFE;
                case COLLAPSE -> COLLAPSE_SAFE;
            };
        }
        return switch (severity) {
            case NONE -> NONE_DEFAULT;
            case WEAK -> WEAK_DEFAULT;
            case HEAVY -> HEAVY_DEFAULT;
            case OVERLOAD -> OVERLOAD_DEFAULT;
            case COLLAPSE -> COLLAPSE_DEFAULT;
        };
    }

    /**
     * The same colour with an alpha derived from how strongly this viewer should see the effect.
     *
     * <p>The floor is deliberate: an effect that is drawn at all stays visible. A viewer who has
     * turned flash down gets a dimmer, steadier ripple, never one that silently disappears —
     * the same "dampen, do not drop" rule {@link ShieldImpactPresentation#flashIntensity} applies
     * to the console border.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @param opacity the effect's current opacity in {@code [0, 1]}, typically intensity faded by
     *     age
     * @return a packed {@code 0xAARRGGBB} value
     */
    public static int argb(
            ShieldImpactSeverity severity, AccessibilityConfig config, double opacity) {
        return (alpha(opacity) << 24) | rgb(severity, config);
    }

    /**
     * The impact core's colour: the severity's own hue pulled toward white, with the same alpha
     * rule as {@link #argb}.
     *
     * <p>Derived from {@link #rgb} rather than a second table, so the colour-safe preference
     * changes the core exactly as it changes the band, and the two always agree on which severity
     * they are showing. The whitening is what makes the core read as the hottest part of the hit
     * without an additive blend or a shader: a near-white centre inside a coloured band.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @param opacity the core's current opacity in {@code [0, 1]}
     * @return a packed {@code 0xAARRGGBB} value
     */
    public static int coreArgb(
            ShieldImpactSeverity severity, AccessibilityConfig config, double opacity) {
        int base = rgb(severity, config);
        int red = whiten((base >> 16) & 0xFF);
        int green = whiten((base >> 8) & 0xFF);
        int blue = whiten(base & 0xFF);
        return (alpha(opacity) << 24) | (red << 16) | (green << 8) | blue;
    }

    private static int whiten(int channel) {
        return (int) Math.round(channel + (0xFF - channel) * CORE_WHITENING);
    }

    private static int alpha(double opacity) {
        if (!Double.isFinite(opacity) || opacity < 0.0 || opacity > 1.0) {
            throw new IllegalArgumentException("opacity must be in [0, 1], got " + opacity);
        }
        return MIN_ALPHA + (int) Math.round((0xFF - MIN_ALPHA) * opacity);
    }
}
