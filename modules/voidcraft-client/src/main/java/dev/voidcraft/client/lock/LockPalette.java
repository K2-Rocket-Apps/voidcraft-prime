package dev.voidcraft.client.lock;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockIndicatorPresentation.QualityBand;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Tone;
import java.util.Objects;

/**
 * Lock colours that honour {@link AccessibilityConfig#colorSafePalette()}.
 *
 * <p>The same reasoning as {@code AlertPalette} and {@code ShieldImpactPalette}: the default ramp is
 * the red-to-green one a red-green colour-vision deficiency flattens exactly where it matters, so
 * the colour-safe variant swaps in Okabe–Ito hues. For quality specifically, the low and high ends
 * also differ in luminance in both palettes, so the ramp survives losing hue altogether.
 *
 * <p>Colour is a second channel here, never the only one. Quality is also a number and a filled
 * meter, the state is a word, and the reason is a sentence.
 *
 * <p>These are the lock's own colours, defined ahead of the shared UI visual language (#148) so the
 * indicator is not blocked on it. Folding them into that palette later is a change to this one
 * file.
 */
public final class LockPalette {

    private static final int[] DEFAULT_TONES = {
        0xFF808890, // IDLE
        0xFF60B0E0, // PROGRESS
        0xFF60E080, // GOOD
        0xFFE0C040, // WARNING
        0xFFFF3030, // CRITICAL
    };
    private static final int[] SAFE_TONES = {
        0xFF808890, // IDLE
        0xFF56B4E9, // PROGRESS
        0xFF009E73, // GOOD
        0xFFE69F00, // WARNING
        0xFFD55E00, // CRITICAL
    };
    private static final int[] DEFAULT_QUALITY = {
        0xFF505860, // NONE
        0xFFFF3030, // LOW
        0xFFE0C040, // MEDIUM
        0xFF60E080, // HIGH
    };
    private static final int[] SAFE_QUALITY = {
        0xFF505860, // NONE
        0xFFD55E00, // LOW
        0xFFE69F00, // MEDIUM
        0xFF56B4E9, // HIGH
    };

    private LockPalette() {
    }

    /**
     * The colour one tone reads as for this viewer.
     *
     * @param tone how loudly the lock reads
     * @param config the viewer's accessibility settings
     * @return a packed opaque {@code 0xAARRGGBB} value
     */
    public static int toneArgb(Tone tone, AccessibilityConfig config) {
        Objects.requireNonNull(tone, "tone");
        Objects.requireNonNull(config, "config");
        return (config.colorSafePalette() ? SAFE_TONES : DEFAULT_TONES)[tone.ordinal()];
    }

    /**
     * The colour a quality meter fills with for this viewer.
     *
     * @param band the coarse reading of delivered quality
     * @param config the viewer's accessibility settings
     * @return a packed opaque {@code 0xAARRGGBB} value
     */
    public static int qualityArgb(QualityBand band, AccessibilityConfig config) {
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(config, "config");
        return (config.colorSafePalette() ? SAFE_QUALITY : DEFAULT_QUALITY)[band.ordinal()];
    }

    /**
     * Two colours blended into one opaque colour.
     *
     * <p>Opaque on purpose. The acquisition ring is a ring of small squares that overlap where the
     * ring is tight, and a translucent square drawn twice blends twice, so a dimmed or pulsing ring
     * drawn with alpha looks lumpy. Blending towards the ring's dim colour instead gives the same
     * fade with every square drawn once, in one colour.
     *
     * @param fromArgb the colour at {@code blend} zero; its alpha is ignored
     * @param toArgb the colour at {@code blend} one; its alpha is ignored
     * @param blend how far from the first towards the second, clamped to {@code [0, 1]}; NaN is zero
     * @return an opaque {@code 0xFFRRGGBB} colour
     */
    public static int mix(int fromArgb, int toArgb, double blend) {
        double t = Double.isNaN(blend) ? 0.0 : Math.max(0.0, Math.min(1.0, blend));
        return 0xFF000000
                | channel(fromArgb, toArgb, t, 16)
                | channel(fromArgb, toArgb, t, 8)
                | channel(fromArgb, toArgb, t, 0);
    }

    private static int channel(int fromArgb, int toArgb, double t, int shift) {
        int from = (fromArgb >>> shift) & 0xFF;
        int to = (toArgb >>> shift) & 0xFF;
        return (int) Math.round(from + (to - from) * t) << shift;
    }

    /**
     * A colour drawn at a fraction of its strength, hue unchanged.
     *
     * @param argb a packed {@code 0xAARRGGBB} colour
     * @param factor the fraction of its alpha to keep; clamped to {@code [0, 1]}, and NaN is zero
     * @return the same colour with its alpha scaled
     */
    public static int scaleAlpha(int argb, double factor) {
        double clamped = Double.isNaN(factor) ? 0.0 : Math.max(0.0, Math.min(1.0, factor));
        int alpha = (int) Math.round((argb >>> 24) * clamped);
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }
}
