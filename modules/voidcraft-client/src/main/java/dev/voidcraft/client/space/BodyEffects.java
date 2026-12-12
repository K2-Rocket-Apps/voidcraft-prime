package dev.voidcraft.client.space;

import java.util.Objects;

/**
 * The two body effects that move or flash, and what the player's accessibility settings do to them (Issue #40).
 *
 * <p>They were decided inside the renderer's pass, where nothing could test them. Both are presentation only and
 * neither is read back by anything:
 * <ul>
 *   <li><b>A star's glare.</b> A star's glare is the brightest thing in the sky and the one most likely to be
 *       uncomfortable. {@code flashReduced} caps its peak, and the viewscreen's nested pass draws it dimmer still
 *       (ADR-0060 D6). It never flickers, whatever the setting.</li>
 *   <li><b>A cloud deck's drift.</b> A deck turns a little faster than the ground under it, and drifts slowly on the
 *       client's own clock so a still body is not a still picture. {@code motionReduced} removes the drift and leaves
 *       only the deck's turn with the body, which is the authoritative spin.</li>
 * </ul>
 */
public final class BodyEffects {

    /** A star's glare peak with no setting asking for less. */
    public static final float GLARE_PEAK = 1.0f;

    /** A star's glare peak when the player asked for less flashing. */
    public static final float GLARE_PEAK_REDUCED = 0.45f;

    /** How much dimmer the viewscreen's nested pass draws a glare. */
    public static final float NESTED_PASS_FACTOR = 0.6f;

    /** How much faster than the ground the cloud deck turns. */
    public static final double DECK_SPIN_RATIO = 0.15;

    /** Radians a second the deck drifts when motion is not reduced. */
    public static final double DECK_DRIFT_RADIANS_PER_SECOND = 0.004;

    /** The drift's clock wraps here, so a long session never loses precision in it. */
    public static final double DRIFT_CLOCK_WRAP_SECONDS = 100_000.0;

    private BodyEffects() {
    }

    /**
     * @param settings this frame's settings
     * @return the peak of a star's glare, 0 to 1
     */
    public static float glare(SkySettings settings) {
        Objects.requireNonNull(settings, "settings");
        float peak = settings.flashReduced() ? GLARE_PEAK_REDUCED : GLARE_PEAK;
        return settings.secondaryPass() ? peak * NESTED_PASS_FACTOR : peak;
    }

    /**
     * @param settings this frame's settings
     * @param spinRadians how far the body has turned (the authoritative spin)
     * @param clockSeconds the client's own clock, for the drift only
     * @return the cloud deck's own turn, in {@code [0, 2π)}
     */
    public static double cloudDeck(SkySettings settings, double spinRadians, double clockSeconds) {
        Objects.requireNonNull(settings, "settings");
        double drift = settings.motionReduced() ? 0.0
                : (clockSeconds % DRIFT_CLOCK_WRAP_SECONDS) * DECK_DRIFT_RADIANS_PER_SECOND;
        double turn = (spinRadians * DECK_SPIN_RATIO + drift) % (2.0 * Math.PI);
        return turn < 0.0 ? turn + 2.0 * Math.PI : turn;
    }
}
