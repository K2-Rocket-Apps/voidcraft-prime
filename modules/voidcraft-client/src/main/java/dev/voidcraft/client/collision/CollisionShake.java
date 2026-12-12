package dev.voidcraft.client.collision;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.weapon.FlakCameraKick;
import java.util.Objects;

/**
 * Issue #684 (E2): the bridge shake of a crash, from what the crew member actually felt (master plan section 12.4).
 *
 * <p>Its only input is D5's experienced jolt for this player, after the inertial dampers (D6) took their share: the
 * {@code voidcraft:crew_jolt} the server sends the player a crash reached. Not damage, not distance, not the event's
 * band: a hit the dampers absorbed entirely is a jolt of zero and shakes nothing. Presentation only: nothing here can
 * change what happened. A viewer who asked for reduced motion gets none, reduced shake a quarter (the share {@link
 * FlakCameraKick#share} gives every camera effect), and the collision settings' shake slider scales what is left, off
 * at zero.
 */
public final class CollisionShake {

    /** Degrees of shake per m/s of experienced velocity change. */
    static final double DEGREES_PER_MPS = 0.12;
    /** The most the view shakes, degrees. */
    public static final double MAX_DEGREES = 4.0;
    private static final double DECAY = 0.82;

    private double shake;
    private double previous;
    private long tick;
    private double lastJolt;

    /**
     * The player felt a crash.
     *
     * @param experienced the velocity change they experienced after the dampers, m/s; zero shakes nothing
     */
    public void jolt(double experienced) {
        if (!Double.isFinite(experienced) || experienced <= 0.0) {
            return;
        }
        lastJolt = experienced;
        shake = Math.min(MAX_DEGREES, shake + experienced * DEGREES_PER_MPS);
    }

    /** One client tick: the shake settles. */
    public void advance() {
        previous = shake;
        shake *= DECAY;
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
     * @param slider the collision settings' shake slider, 0 (off) to 1
     * @return pitch, yaw and roll, degrees
     */
    public double[] offset(double partialTick, AccessibilityConfig config, double slider) {
        Objects.requireNonNull(config, "config");
        double share = share(config, slider);
        if (share <= 0.0) {
            return new double[] {0.0, 0.0, 0.0};
        }
        double t = Double.isFinite(partialTick) ? Math.max(0.0, Math.min(1.0, partialTick)) : 0.0;
        double s = (previous + (shake - previous) * t) * share;
        double time = tick + t;
        return new double[] {s * Math.sin(time * 3.1) * 0.7, s * Math.sin(time * 2.6 + 1.1) * 0.4,
            s * Math.sin(time * 4.3 + 0.6)};
    }

    /**
     * @param config the viewer's accessibility settings
     * @param slider the shake slider
     * @return the share of the shake the viewer gets
     */
    public static double share(AccessibilityConfig config, double slider) {
        double scaled = Double.isFinite(slider) ? Math.max(0.0, Math.min(1.0, slider)) : 0.0;
        return FlakCameraKick.share(config) * scaled;
    }

    /** @return the shake now, degrees, before the viewer's share */
    public double amplitude() {
        return shake;
    }

    /** @return the last jolt felt, m/s */
    public double lastJolt() {
        return lastJolt;
    }

    /** @return true while there is anything to apply */
    public boolean active() {
        return shake > 0.0 || previous > 0.0;
    }

    /** Settles at once: a new connection. */
    public void reset() {
        shake = 0.0;
        previous = 0.0;
    }
}
