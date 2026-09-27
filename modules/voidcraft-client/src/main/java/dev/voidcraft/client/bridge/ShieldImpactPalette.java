package dev.voidcraft.client.bridge;

import dev.voidcraft.model.shield.ShieldColour;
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

    /**
     * Issue #151: a "shields restored" green, deliberately outside the blue-to-red severity ramp
     * so recovery never reads as a lighter version of an absorbed hit.
     */
    private static final int RECOVERY_DEFAULT = 0x2ECC71;

    /** The Okabe & Ito set's remaining member, bluish green: recovery's colour-safe counterpart. */
    private static final int RECOVERY_SAFE = 0x009E73;

    /**
     * The field itself, as the struck section of lattice lights up: an electric blue, the colour a
     * standing shield is drawn in whatever hit it, so the severity ramp stays on the band and core
     * while the section reads as <i>shield</i>. Only an overflow or a collapse turns the section
     * itself their colour, because then the field is what is failing.
     */
    private static final int FIELD_DEFAULT = 0x3FA9FF;

    /** Okabe & Ito's sky blue: the field's colour-safe counterpart, lighter than the safe ramp's blue. */
    private static final int FIELD_SAFE = 0x56B4E9;

    /*
     * The shield bubble (ADR-0060 D10, D13): the colour the whole field glows when a hit lights it,
     * whatever the severity, chosen per ship by its crew. The severity is the colour at the point of
     * the hit, not of the bubble. Blue is every ship's default; green is the reference art's, and the
     * bubble's only colour before D13.
     */
    private static final int BUBBLE_BLUE_DEFAULT = 0x4DA6FF;
    private static final int BUBBLE_GREEN_DEFAULT = 0x5CF08A;
    private static final int BUBBLE_AMBER_DEFAULT = 0xFFB347;
    private static final int BUBBLE_VIOLET_DEFAULT = 0xB57CFF;

    /*
     * The colour-safe bubbles: Okabe & Ito's sky blue, bluish green, orange and reddish purple — hues
     * chosen to stay distinct under the common colour-vision deficiencies. They sit within a few
     * percent of each other in luma, so they are told apart by hue, not by lightness (ADR-0060 D13).
     */
    private static final int BUBBLE_BLUE_SAFE = 0x56B4E9;
    private static final int BUBBLE_GREEN_SAFE = 0x009E73;
    private static final int BUBBLE_AMBER_SAFE = 0xE69F00;
    private static final int BUBBLE_VIOLET_SAFE = 0xCC79A7;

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

    /**
     * The opaque RGB the struck section of field reads as for this viewer: the field's own blue
     * while it holds, and the severity's colour once it is overflowing or collapsing.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0x00RRGGBB} value
     */
    public static int fieldRgb(ShieldImpactSeverity severity, AccessibilityConfig config) {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(config, "config");
        return switch (severity) {
            case OVERLOAD, COLLAPSE -> rgb(severity, config);
            case NONE, WEAK, HEAVY -> config.colorSafePalette() ? FIELD_SAFE : FIELD_DEFAULT;
        };
    }

    /**
     * {@link #fieldRgb} with the same alpha rule as {@link #argb}.
     *
     * @param severity the committed outcome
     * @param config the viewer's accessibility settings
     * @param opacity the section's current opacity in {@code [0, 1]}
     * @return a packed {@code 0xAARRGGBB} value
     */
    public static int fieldArgb(ShieldImpactSeverity severity, AccessibilityConfig config, double opacity) {
        return (alpha(opacity) << 24) | fieldRgb(severity, config);
    }

    /**
     * The opaque RGB a ship's chosen bubble colour reads as for this viewer (ADR-0060 D13).
     *
     * @param config the viewer's accessibility settings
     * @param colour the colour the struck ship's crew chose
     * @return a packed {@code 0x00RRGGBB} value
     */
    public static int bubbleRgb(AccessibilityConfig config, ShieldColour colour) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(colour, "colour");
        if (config.colorSafePalette()) {
            return switch (colour) {
                case BLUE -> BUBBLE_BLUE_SAFE;
                case GREEN -> BUBBLE_GREEN_SAFE;
                case AMBER -> BUBBLE_AMBER_SAFE;
                case VIOLET -> BUBBLE_VIOLET_SAFE;
            };
        }
        return switch (colour) {
            case BLUE -> BUBBLE_BLUE_DEFAULT;
            case GREEN -> BUBBLE_GREEN_DEFAULT;
            case AMBER -> BUBBLE_AMBER_DEFAULT;
            case VIOLET -> BUBBLE_VIOLET_DEFAULT;
        };
    }

    /**
     * The shield bubble's colour for this viewer, at full alpha: the renderer sets the brightness.
     *
     * @param config the viewer's accessibility settings
     * @param colour the colour the struck ship's crew chose
     * @return a packed {@code 0xFFRRGGBB} value
     */
    public static int bubbleArgb(AccessibilityConfig config, ShieldColour colour) {
        return 0xFF000000 | bubbleRgb(config, colour);
    }

    /**
     * The opaque RGB the recovery presentation reads as for this viewer.
     *
     * @param config the viewer's accessibility settings
     * @return a packed {@code 0x00RRGGBB} value
     */
    public static int recoveryRgb(AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        return config.colorSafePalette() ? RECOVERY_SAFE : RECOVERY_DEFAULT;
    }

    /**
     * The recovery colour with an alpha derived from its current fade-in intensity.
     *
     * @param config the viewer's accessibility settings
     * @param opacity the effect's current opacity in {@code [0, 1]}
     * @return a packed {@code 0xAARRGGBB} value
     */
    public static int recoveryArgb(AccessibilityConfig config, double opacity) {
        return (alpha(opacity) << 24) | recoveryRgb(config);
    }

    /**
     * The recovery presentation's core colour: its own hue pulled toward white, matching
     * {@link #coreArgb}'s rule for a severity's core.
     *
     * @param config the viewer's accessibility settings
     * @param opacity the core's current opacity in {@code [0, 1]}
     * @return a packed {@code 0xAARRGGBB} value
     */
    public static int recoveryCoreArgb(AccessibilityConfig config, double opacity) {
        int base = recoveryRgb(config);
        int red = whiten((base >> 16) & 0xFF);
        int green = whiten((base >> 8) & 0xFF);
        int blue = whiten(base & 0xFF);
        return (alpha(opacity) << 24) | (red << 16) | (green << 8) | blue;
    }

    /**
     * A severity's colour pulled part-way toward grey, for the sustained-overload presentation.
     *
     * <p>Luminance-preserving: the grey target is the same colour's own perceptual brightness, so
     * desaturating never also darkens or lightens the patch — only how colourful it reads changes,
     * which is the "field flickers and desaturates" Issue #151 asks for as a channel distinct from
     * opacity.
     *
     * @param severity the committed outcome the base colour comes from
     * @param config the viewer's accessibility settings
     * @param opacity the layer's current opacity in {@code [0, 1]}
     * @param desaturation how far toward grey to pull the colour, {@code [0, 1]}
     * @return a packed {@code 0xAARRGGBB} value
     */
    public static int desaturatedArgb(
            ShieldImpactSeverity severity, AccessibilityConfig config, double opacity,
            double desaturation) {
        if (!Double.isFinite(desaturation) || desaturation < 0.0 || desaturation > 1.0) {
            throw new IllegalArgumentException(
                    "desaturation must be in [0, 1], got " + desaturation);
        }
        int base = rgb(severity, config);
        int red = (base >> 16) & 0xFF;
        int green = (base >> 8) & 0xFF;
        int blue = base & 0xFF;
        int grey = (int) Math.round(0.299 * red + 0.587 * green + 0.114 * blue);
        int desatRed = towards(red, grey, desaturation);
        int desatGreen = towards(green, grey, desaturation);
        int desatBlue = towards(blue, grey, desaturation);
        return (alpha(opacity) << 24) | (desatRed << 16) | (desatGreen << 8) | desatBlue;
    }

    private static int towards(int channel, int target, double amount) {
        return (int) Math.round(channel + (target - channel) * amount);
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
