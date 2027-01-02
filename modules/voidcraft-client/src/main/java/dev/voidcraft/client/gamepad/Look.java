package dev.voidcraft.client.gamepad;

/**
 * How far the right stick turns the view in one drawn frame.
 *
 * <p>The view must turn in every frame, as it does for a mouse. Turned in the game's ticks it stands still for several
 * frames and then jumps, 20 times a second, however fast the game draws.
 */
public final class Look {

    /** A game that stood still must not throw the view round when it goes on. */
    private static final double LONGEST_FRAME = 0.1;
    private static final double STARTS = 0.045;
    private static final double STOPS = 0.012;
    private static final double BOOST_AT = 0.93;
    private static final double BOOST_AFTER = 0.18;
    private static final double BOOST_TAKES = 0.35;
    private static final double BOOST = 0.6;

    private double speedX;
    private double speedY;
    private double full;

    /** Forgets what was turning. */
    public void reset() {
        speedX = 0;
        speedY = 0;
        full = 0;
    }

    /**
     * Turns for one frame.
     *
     * @param x the stick, right positive, after its dead zone
     * @param y the stick, down positive
     * @param seconds since the last frame
     * @param profile how fast this player wants it
     * @return degrees to turn right and down
     */
    public double[] turn(double x, double y, double seconds, Profile profile) {
        double dt = Math.max(0, Math.min(LONGEST_FRAME, seconds));
        double push = Math.min(1, Math.hypot(x, y));
        if (!Double.isFinite(push) || push == 0) {
            push = 0;
            full = 0;
        } else {
            full = push >= BOOST_AT ? full + dt : 0;
        }
        // Fine near the middle, fast at the rim.
        double gain = push == 0 ? 0 : (0.3 + 0.7 * push * push);
        double boost = profile.boost ? 1 + BOOST * smooth((full - BOOST_AFTER) / BOOST_TAKES) : 1;
        double wantX = push == 0 ? 0 : x * gain * boost * profile.lookX;
        double wantY = push == 0 ? 0 : y * gain * profile.lookY * (profile.invertLook ? -1 : 1);
        double slow = push == 0 ? STOPS : STARTS * profile.smoothing / 50.0;
        double fromX = speedX;
        double fromY = speedY;
        double left = slow <= 0 ? 0 : Math.exp(-dt / slow);
        speedX = wantX + (fromX - wantX) * left;
        speedY = wantY + (fromY - wantY) * left;
        if (push == 0 && Math.hypot(speedX, speedY) < 0.5) {
            speedX = 0;
            speedY = 0;
        }
        // The exact way travelled while the speed eases, so that it does not depend on the frame rate.
        double eased = slow * (1 - left);
        return new double[] {wantX * dt + (fromX - wantX) * eased, wantY * dt + (fromY - wantY) * eased};
    }

    private static double smooth(double t) {
        double s = Math.max(0, Math.min(1, t));
        return s * s * (3 - 2 * s);
    }
}
