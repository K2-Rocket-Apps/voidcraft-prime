package dev.voidcraft.model.collision;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * The pure kernel of scrapes and glancing blows (Issue #676, C9; master plan sections 3.4, 4.4 and 4.5).
 *
 * <p>A contact's relative velocity splits into the closing speed along the normal, which crushes (B2, C2), and the slip
 * in the contact plane, which does sliding work {@code W_slide = F_t * s}: the tangential force, bounded by friction
 * times the normal force, times the distance slipped this step. No slip, no work; a resting contact under static
 * friction credits nothing. The credited work never exceeds what the pair measurably lost in the contact plane over the
 * same interval, so Voidcraft never invents energy Valkyrien Skies' own friction did not take.
 */
public final class ScrapeMath {
    /** Below this slip (m/s) a contact is static: no sliding work. */
    public static final double STATIC_SLIP = 0.05;

    private ScrapeMath() {
    }

    /**
     * How an approach's kinetic energy divides between the normal (crush) and the contact plane (slide).
     *
     * @param normal the fraction of the relative kinetic energy along the normal, {@code cos^2} of the incidence
     * @param sliding the complementary fraction in the contact plane
     */
    public record Split(double normal, double sliding) {
        public Split {
            if (!(normal >= 0 && normal <= 1) || !(sliding >= 0 && sliding <= 1)) {
                throw new IllegalArgumentException("energy fractions must be within 0..1");
            }
        }
    }

    /**
     * @param incidenceDegrees the angle between the relative velocity and the contact normal: 0 is head-on, 90 grazing
     * @return the energy split; 0/30/60/90 degrees give normal 1, 0.75, 0.25 and 0
     */
    public static Split split(double incidenceDegrees) {
        if (!(incidenceDegrees >= 0 && incidenceDegrees <= 90)) {
            throw new IllegalArgumentException("incidence must be within 0..90 degrees");
        }
        double cos = Math.cos(Math.toRadians(incidenceDegrees));
        double normal = incidenceDegrees == 90 ? 0 : Math.min(1, cos * cos);
        return new Split(normal, 1 - normal);
    }

    /**
     * The friction coefficient of a pair of surfaces: the geometric mean of their coefficients, so a frictionless
     * surface on either side slides freely.
     *
     * @param a one surface
     * @param b the other
     * @return the pair's coefficient
     */
    public static double friction(MechanicalMaterialProfile a, MechanicalMaterialProfile b) {
        return Math.sqrt(a.frictionCoefficient() * b.frictionCoefficient());
    }

    /**
     * One step's sliding work.
     *
     * @param mu the pair's friction coefficient
     * @param normalForceNewtons the normal force pressing the surfaces together: the impact force, or the support load
     *     of a body resting and sliding
     * @param slipSpeed the contact point's relative speed in the contact plane, m/s
     * @param stepSeconds the step
     * @param measuredTangentialLossJoules what the pair's relative motion in the contact plane measurably lost over the
     *     step; the credited work never exceeds it
     * @return the work credited, whole joules, rounded down
     */
    public static long slideWork(double mu, double normalForceNewtons, double slipSpeed, double stepSeconds,
            double measuredTangentialLossJoules) {
        if (!(mu >= 0) || !(normalForceNewtons >= 0) || !(slipSpeed >= 0) || !(stepSeconds > 0)
                || !Double.isFinite(mu + normalForceNewtons + slipSpeed + stepSeconds)) {
            throw new IllegalArgumentException("slide inputs must be finite and nonnegative");
        }
        if (slipSpeed < STATIC_SLIP || !(measuredTangentialLossJoules > 0)) {
            return 0;
        }
        double work = Math.min(mu * normalForceNewtons * slipSpeed * stepSeconds, measuredTangentialLossJoules);
        return work >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) Math.floor(work);
    }

    /**
     * Shares sliding work between two surfaces by their shear resistance (the same coupling as C2's crush): the softer
     * surface wears more. A rigid or protected side ({@code null}) takes nothing.
     *
     * @param work the work to share
     * @param a one side's surface, or null when rigid or protected
     * @param b the other's, or null
     * @return work to A and to B; any remainder neither surface can take goes to neither
     */
    public static long[] share(long work, MechanicalMaterialProfile a, MechanicalMaterialProfile b) {
        if (work < 0) {
            throw new IllegalArgumentException("work must be nonnegative");
        }
        if (a == null && b == null) {
            return new long[] {0, 0};
        }
        if (a == null) {
            return new long[] {0, work};
        }
        if (b == null) {
            return new long[] {work, 0};
        }
        // Compliance is the inverse of shear yield: the weaker surface gives way more.
        double ca = 1.0 / a.shearYieldPa();
        double cb = 1.0 / b.shearYieldPa();
        long toA = Math.round(work * (ca / (ca + cb)));
        return new long[] {toA, work - toA};
    }

    /**
     * The surface cells a patch's footprint enters as it slides from one ship-local position to the next, in order of
     * travel and without repeats: the track. A grazing pass yields a long line of cells, never a round hole.
     *
     * @param from where the footprint's centre was, ship-local metres
     * @param to where it is now
     * @param halfWidth the footprint's half width across the track, metres
     * @param across a unit vector in the contact plane across the track
     * @param maxCells the most cells returned
     * @return the cells entered, first touched first
     */
    public static List<BlockCell> track(double[] from, double[] to, double halfWidth, double[] across, int maxCells) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(across, "across");
        if (from.length != 3 || to.length != 3 || across.length != 3 || !(halfWidth >= 0) || maxCells < 1) {
            throw new IllegalArgumentException("invalid track");
        }
        double dx = to[0] - from[0];
        double dy = to[1] - from[1];
        double dz = to[2] - from[2];
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int along = Math.max(1, (int) Math.ceil(length / 0.5));
        int wide = Math.max(0, (int) Math.ceil(halfWidth / 0.5));
        var cells = new LinkedHashSet<BlockCell>();
        for (int i = 1; i <= along && cells.size() < maxCells; i++) {
            double t = (double) i / along;
            double cx = from[0] + dx * t;
            double cy = from[1] + dy * t;
            double cz = from[2] + dz * t;
            for (int k = 0; k <= 2 * wide && cells.size() < maxCells; k++) {
                // Centre first, then alternating sides: deterministic order across the track.
                int step = (k + 1) / 2 * (k % 2 == 1 ? 1 : -1);
                double offset = wide == 0 ? 0 : Math.min(halfWidth, Math.abs(step) * 0.5) * Integer.signum(step);
                cells.add(new BlockCell((int) Math.floor(cx + across[0] * offset),
                        (int) Math.floor(cy + across[1] * offset), (int) Math.floor(cz + across[2] * offset)));
            }
        }
        return new ArrayList<>(cells);
    }
}
