package dev.voidcraft.client.hud;

/**
 * Where to aim a round so it meets a target moving at a constant velocity: the lead pip's
 * arithmetic, and nothing else.
 *
 * <p>With the target at {@code p} relative to the shooter, closing at a relative velocity {@code v},
 * and a round leaving at speed {@code s} in whatever direction it is aimed, the round meets the
 * target at the first positive {@code t} with {@code |p + v t| = s t}. That is the quadratic
 * {@code (v·v − s²) t² + 2 (p·v) t + p·p = 0}. The pip is drawn at {@code p + v t}.
 *
 * <p>Relative velocity is the target's minus the shooter's, because a round leaves the muzzle carrying
 * the ship's own motion. A shooter whose own velocity is unknown therefore has no solution at all —
 * the overlay hides the pip then, rather than solving as if the ship were standing still.
 */
public final class LeadSolution {

    private LeadSolution() {
    }

    /**
     * The time until a round fired now meets the target.
     *
     * @param px the target's offset from the shooter, metres east
     * @param py metres up
     * @param pz metres south
     * @param vx the target's velocity relative to the shooter, metres per second east
     * @param vy metres per second up
     * @param vz metres per second south
     * @param roundSpeed the round's muzzle speed, metres per second
     * @return the earliest positive time in seconds, or NaN when the round can never catch the target,
     *     or when any input is not finite or the speed is not positive
     */
    public static double interceptSeconds(
            double px, double py, double pz, double vx, double vy, double vz, double roundSpeed) {
        if (!(roundSpeed > 0.0) || !Double.isFinite(roundSpeed)
                || !Double.isFinite(px + py + pz + vx + vy + vz)) {
            return Double.NaN;
        }
        double a = vx * vx + vy * vy + vz * vz - roundSpeed * roundSpeed;
        double b = 2.0 * (px * vx + py * vy + pz * vz);
        double c = px * px + py * py + pz * pz;
        if (c == 0.0) {
            return Double.NaN;
        }
        if (Math.abs(a) < 1e-9 * roundSpeed * roundSpeed) {
            // The round and the target are equally fast: the one root of the linear equation.
            return b < 0.0 ? positiveOrNaN(-c / b) : Double.NaN;
        }
        double discriminant = b * b - 4.0 * a * c;
        if (discriminant < 0.0) {
            return Double.NaN;
        }
        double root = Math.sqrt(discriminant);
        double first = (-b - root) / (2.0 * a);
        double second = (-b + root) / (2.0 * a);
        double earliest = Math.min(first, second);
        double latest = Math.max(first, second);
        return earliest > 0.0 ? earliest : positiveOrNaN(latest);
    }

    private static double positiveOrNaN(double seconds) {
        return seconds > 0.0 ? seconds : Double.NaN;
    }
}
