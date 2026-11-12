package dev.voidcraft.model.weapon;

import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure arithmetic for a Nullstar detonation's directional punch corridor: the punch/radial split
 * of the shot budget, the per-pulse energy, the centre-out lateral lattice, and the lattice basis.
 *
 * <p>All splits are exact integers: {@code punchShare + radialShare == budget} and the pulse
 * energies sum to the punch share, with the integer remainder carried by the centre pulse.
 */
public final class NullstarCorridor {

    private static final WorldVector UP = new WorldVector(0, 1, 0);
    private static final WorldVector EAST = new WorldVector(1, 0, 0);

    private NullstarCorridor() {}

    /**
     * Energy reserved for the directional punch corridor.
     *
     * @param budget shot budget, at least zero
     * @return {@code budget * PUNCH_PERMILLE / 1000}, rounded down
     */
    public static int punchShare(int budget) {
        return (int) ((long) budget * NullstarTuning.PUNCH_PERMILLE / 1000L);
    }

    /**
     * Energy left for the radial shockwave.
     *
     * @param budget shot budget, at least zero
     * @return {@code budget - punchShare(budget)}
     */
    public static int radialShare(int budget) {
        return budget - punchShare(budget);
    }

    /**
     * Energy of corridor pulse {@code i}; pulse 0 (the centre) carries the division remainder.
     *
     * @param t grade tunings
     * @param punch punch share being divided
     * @param i zero-based pulse index
     * @return that pulse's energy
     */
    public static int pulseEnergy(NullstarTuning t, int punch, int i) {
        return punch / t.punchPulses() + (i == 0 ? punch % t.punchPulses() : 0);
    }

    /**
     * Lateral {@code {u, v}} lattice offsets of the corridor pulses, centre first, then by
     * Chebyshev ring, then Manhattan distance, then {@code u}, then {@code v}. The light grade keeps
     * only the plus shape ({@code |u|+|v| <= 1}).
     *
     * @param t grade tunings
     * @return exactly {@code t.punchPulses()} distinct offsets
     */
    public static List<int[]> lateralOffsets(NullstarTuning t) {
        int h = t.corridorHalfWidth();
        List<int[]> all = new ArrayList<>();
        for (int u = -h; u <= h; u++) {
            for (int v = -h; v <= h; v++) {
                all.add(new int[] {u, v});
            }
        }
        if (t.punchPulses() == 5) {
            all.removeIf(o -> Math.abs(o[0]) + Math.abs(o[1]) > 1);
        }
        all.sort(Comparator.<int[]>comparingInt(o -> Math.max(Math.abs(o[0]), Math.abs(o[1])))
                .thenComparingInt(o -> Math.abs(o[0]) + Math.abs(o[1]))
                .thenComparingInt(o -> o[0])
                .thenComparingInt(o -> o[1]));
        if (all.size() != t.punchPulses()) {
            throw new IllegalStateException(
                    "corridor lattice " + all.size() + " != pulses " + t.punchPulses());
        }
        return List.copyOf(all);
    }

    /**
     * Two unit vectors perpendicular to {@code forward} and to each other, chosen deterministically:
     * {@code u = normalize(forward x UP)} (or {@code x EAST} when forward is near vertical) and
     * {@code v = u x forward}.
     *
     * @param forward impact direction, non-zero
     * @return {@code {u, v}}
     */
    public static WorldVector[] basis(WorldVector forward) {
        WorldVector f = unit(forward);
        WorldVector ref = Math.abs(f.dot(UP)) > 0.99 ? EAST : UP;
        WorldVector u = unit(f.cross(ref));
        WorldVector v = unit(u.cross(f));
        return new WorldVector[] {u, v};
    }

    private static WorldVector unit(WorldVector w) {
        double len = w.length();
        if (!(len > 0)) {
            throw new IllegalArgumentException("vector must be non-zero");
        }
        return w.scaled(1.0 / len);
    }
}
