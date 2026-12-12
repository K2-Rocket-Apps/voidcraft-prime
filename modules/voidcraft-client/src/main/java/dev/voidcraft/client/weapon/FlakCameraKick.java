package dev.voidcraft.client.weapon;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * The flak cannon's camera feel (Issue #716, Stage 6): a short kick when a gun near the viewer fires, and a shake
 * when a shell bursts or strikes near them, both proportional to the gun's class and both reducible.
 *
 * <p>Pure and client-local: fed by the committed shot, burst and impact packets the renderer already receives, so
 * nothing here predicts a shot. A viewer who asked for reduced motion gets none of it; one who asked for reduced
 * shake gets a quarter. Every impulse is capped, so a whole capital battery firing at once kicks no harder than
 * {@link #MAX_KICK_DEGREES} and shakes no harder than {@link #MAX_SHAKE_DEGREES}.
 */
public final class FlakCameraKick {

    /** The view's pitch kick from one muzzle at point blank, degrees, per class, light to strategic. */
    static final double[] KICK = {0.35, 0.7, 1.6, 2.0, 2.4};
    /** How far a muzzle's kick reaches, metres, per class. */
    static final double[] KICK_METRES = {10.0, 16.0, 28.0, 36.0, 44.0};
    /** One burst's shake at point blank, degrees, per class. */
    static final double[] SHAKE = {0.5, 1.0, 2.2, 2.8, 3.4};
    /** How far a burst's shake reaches, metres, per class. */
    static final double[] SHAKE_METRES = {18.0, 28.0, 48.0, 62.0, 76.0};
    /**
     * The per-class arrays' index: size order from light (0) to strategic (4), never the declaration ordinal
     * (ADR-0174 D1).
     */
    static int index(ComponentGrade grade) {
        return Objects.requireNonNull(grade, "grade").sizeRank() - 1;
    }

    /** A hit on the viewer's own hull shakes this much more than a burst at the same distance. */
    static final double IMPACT_GAIN = 1.4;

    /** The most the view is kicked, degrees. */
    public static final double MAX_KICK_DEGREES = 2.5;
    /** The most the view shakes, degrees. */
    public static final double MAX_SHAKE_DEGREES = 3.0;
    /** A reduced-shake viewer's share. */
    public static final double REDUCED_SHARE = 0.25;

    private static final double KICK_DECAY = 0.55;
    private static final double SHAKE_DECAY = 0.72;

    private double kick;
    private double previousKick;
    private double shake;
    private double previousShake;
    private long tick;

    /**
     * A gun fired.
     *
     * @param grade its class
     * @param distance metres from the viewer to its muzzle
     */
    public void fired(ComponentGrade grade, double distance) {
        int g = index(grade);
        kick = Math.min(MAX_KICK_DEGREES, kick + KICK[g] * falloff(distance, KICK_METRES[g]));
    }

    /**
     * A shell burst, or struck a ship.
     *
     * @param grade its class
     * @param distance metres from the viewer
     * @param strength the hit's share of a full shell, 0 to 1; a burst in the air is 1
     * @param onOwnShip true when it struck the ship the viewer stands on
     */
    public void burst(ComponentGrade grade, double distance, double strength, boolean onOwnShip) {
        int g = index(grade);
        double unit = Double.isFinite(strength) ? Math.max(0.0, Math.min(1.0, strength)) : 0.0;
        double reach = SHAKE_METRES[g] * (onOwnShip ? 1.5 : 1.0);
        double impulse = SHAKE[g] * unit * falloff(distance, reach) * (onOwnShip ? IMPACT_GAIN : 1.0);
        shake = Math.min(MAX_SHAKE_DEGREES, shake + impulse);
    }

    /** One client tick: both settle. */
    public void advance() {
        previousKick = kick;
        previousShake = shake;
        kick = kick * KICK_DECAY;
        shake = shake * SHAKE_DECAY;
        if (kick < 1e-3) {
            kick = 0.0;
        }
        if (shake < 1e-3) {
            shake = 0.0;
        }
        tick++;
    }

    /**
     * The view's offset this frame.
     *
     * @param partialTick the frame's share of the tick
     * @param config the viewer's accessibility settings
     * @return pitch, yaw and roll, degrees
     */
    public double[] offset(double partialTick, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        double share = share(config);
        if (share <= 0.0) {
            return new double[] {0.0, 0.0, 0.0};
        }
        double t = Double.isFinite(partialTick) ? Math.max(0.0, Math.min(1.0, partialTick)) : 0.0;
        double k = (previousKick + (kick - previousKick) * t) * share;
        double s = (previousShake + (shake - previousShake) * t) * share;
        double time = tick + t;
        // Incommensurate rates, so the shake never settles into a visible loop.
        double pitch = -k + s * Math.sin(time * 2.9) * 0.6;
        double yaw = s * Math.sin(time * 2.3 + 1.7) * 0.5;
        double roll = s * Math.sin(time * 3.7 + 0.4) * 0.8;
        return new double[] {pitch, yaw, roll};
    }

    /** @return true while there is anything to apply */
    public boolean active() {
        return kick > 0.0 || shake > 0.0 || previousKick > 0.0 || previousShake > 0.0;
    }

    /** Settles everything at once: a new connection. */
    public void reset() {
        kick = 0.0;
        previousKick = 0.0;
        shake = 0.0;
        previousShake = 0.0;
    }

    /**
     * @param config the viewer's accessibility settings
     * @return the share of the feel a viewer gets: none for reduced motion, a quarter for reduced shake
     */
    public static double share(AccessibilityConfig config) {
        if (config.motionReduced()) {
            return 0.0;
        }
        return config.shakeReduced() ? REDUCED_SHARE : 1.0;
    }

    private static double falloff(double distance, double reach) {
        if (!Double.isFinite(distance) || distance >= reach) {
            return 0.0;
        }
        double near = 1.0 - Math.max(0.0, distance) / reach;
        return near * near;
    }
}
