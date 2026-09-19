package dev.voidcraft.contract.pointdefense;

import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import java.util.Objects;
import java.util.Optional;

/**
 * How one hull's point-defense array is set, as its own Tactical seat is shown it: how many mounts
 * are in each {@link PointDefenseMode}.
 *
 * <p>Point-defense engagement is autonomous and already visible in the world as tracer fire, but a
 * crew that has switched half its array off has no way to read that from outside the hull. This is
 * the one line that says so, and it is deliberately only a count per mode: it names no mount, no
 * component key, no cell and no target, because what a console is owed is how the array is set, not
 * where its mounts are or what they last shot at.
 *
 * <p>Gated by role, not merely by ship: {@code ScienceReplicationHook} publishes it only to a seat
 * whose role holds the {@code WEAPONS} command domain, which is the domain the mode-change command
 * itself requires — so what a seat may see is what it may ask for.
 *
 * <p><b>A projection of no mounts cannot exist.</b> A ship with no operational point-defense mount is
 * reported by the absence of this record, exactly as an observer with no designation has no
 * {@code TargetSolutionProjection}: a readout that permanently said "no point defense" would be a
 * line a crew learns to stop reading.
 *
 * @param off mounts that never engage
 * @param auto mounts that engage qualifying threats without an order
 * @param manual mounts that engage only when ordered
 */
public record PointDefenseProjection(int off, int auto, int manual) {

    /**
     * The largest count one mode may carry: the ceiling the unsigned byte it rides as can hold.
     * {@code ScienceProjectionCodec} writes each count as one byte, so a value past this would
     * silently wrap on the wire rather than refuse.
     */
    public static final int MAXIMUM_MOUNTS_PER_MODE = 255;

    public PointDefenseProjection {
        requireInRange(off, "off");
        requireInRange(auto, "auto");
        requireInRange(manual, "manual");
        if (off + auto + manual == 0) {
            throw new IllegalArgumentException(
                    "a point-defense projection must describe at least one mount; a ship with none has no projection");
        }
    }

    /**
     * Projects a ship's committed mode counts.
     *
     * <p>A count above {@link #MAXIMUM_MOUNTS_PER_MODE} saturates rather than throws. This runs in
     * the publish phase of a live tick for every observer, where an exception would silence the
     * whole Science report over a display value, and a readout that says 255 is honest enough about
     * an array that large.
     *
     * @param counts the authoritative per-mode counts
     * @return the projection, empty for a ship with no operational mount
     */
    public static Optional<PointDefenseProjection> from(PointDefenseModeCounts counts) {
        Objects.requireNonNull(counts, "counts");
        if (counts.total() == 0) {
            return Optional.empty();
        }
        return Optional.of(new PointDefenseProjection(
                saturate(counts.off()), saturate(counts.auto()), saturate(counts.manual())));
    }

    /**
     * How many mounts hold one mode.
     *
     * @param mode the mode
     * @return that mode's count
     */
    public int of(PointDefenseMode mode) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case OFF -> off;
            case AUTO -> auto;
            case MANUAL -> manual;
        };
    }

    /**
     * How many mounts the readout describes, whatever their mode.
     *
     * @return the sum of the three counts
     */
    public int total() {
        return off + auto + manual;
    }

    private static int saturate(int count) {
        return Math.min(count, MAXIMUM_MOUNTS_PER_MODE);
    }

    private static void requireInRange(int count, String name) {
        if (count < 0 || count > MAXIMUM_MOUNTS_PER_MODE) {
            throw new IllegalArgumentException(
                    name + " must be 0.." + MAXIMUM_MOUNTS_PER_MODE + ", got " + count);
        }
    }
}
