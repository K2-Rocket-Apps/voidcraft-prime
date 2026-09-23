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
 * the ship's own motion. A shooter whose own velocity is unknown therefore has no solution for a finite
 * round — the overlay hides the pip then, rather than solving as if the ship were standing still.
 *
 * <p>An energy weapon is the limit {@code s → ∞}: ADR-0028 resolves a beam or spinal shot as a raycast
 * in the tick it fires, so the round meets the target now, at {@code t = 0}, whatever either ship is
 * doing (Issue #224). {@link #HITSCAN} names that speed, and the one piece of lead left is carrying a
 * believed position forward over its age, which {@link #extrapolated} does.
 */
public final class LeadSolution {

    /** The round speed of a weapon that resolves in the tick it fires: an energy weapon's. */
    public static final double HITSCAN = Double.POSITIVE_INFINITY;

    /** Server ticks per second, the rate a contact's age is counted in. */
    public static final double TICKS_PER_SECOND = 20.0;

    private LeadSolution() {
    }

    /**
     * One component of a believed position carried forward to now.
     *
     * <p>A disclosed position is where the target was when it was last observed, {@code ageTicks}
     * ago. With its disclosed velocity it has moved on by {@code velocity × age} since, and that is
     * where a round fired now has to go — which is exactly the whole of the lead for a
     * {@link #HITSCAN} weapon. It assumes the target held its velocity, which is why the overlay does
     * not lead a track the server has marked degraded or stale.
     *
     * @param believed the believed component, metres
     * @param velocity the disclosed velocity component, metres per second over the ground
     * @param ageTicks ticks since the observation, not negative
     * @return the component now
     */
    public static double extrapolated(double believed, double velocity, int ageTicks) {
        return believed + velocity * (ageTicks / TICKS_PER_SECOND);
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
     * @param roundSpeed the round's muzzle speed, metres per second, or {@link #HITSCAN}
     * @return the earliest positive time in seconds; zero for a {@link #HITSCAN} weapon; NaN when the
     *     round can never catch the target, the target is at the muzzle, any offset or velocity is not
     *     finite, or the speed is not positive
     */
    public static double interceptSeconds(
            double px, double py, double pz, double vx, double vy, double vz, double roundSpeed) {
        if (!(roundSpeed > 0.0) || !Double.isFinite(px + py + pz + vx + vy + vz)) {
            return Double.NaN;
        }
        if (roundSpeed == HITSCAN) {
            return px == 0.0 && py == 0.0 && pz == 0.0 ? Double.NaN : 0.0;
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
