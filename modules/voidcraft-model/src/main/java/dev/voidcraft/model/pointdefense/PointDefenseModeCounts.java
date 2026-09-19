package dev.voidcraft.model.pointdefense;

import java.util.Objects;

/**
 * How many of one ship's operational point-defense mounts are in each {@link PointDefenseMode}.
 *
 * <p>A ship carries any number of mounts and each holds its own mode, so "the active mode" of a hull
 * is not one value: a crew may have switched half an array off. A Tactical readout needs the
 * whole answer, and a count per mode is the smallest form of it that does not name a mount — which
 * is why this carries no {@code ComponentKey}: what a console is told is how the array is set, not
 * where its mounts are.
 *
 * @param off mounts that never engage
 * @param auto mounts that engage qualifying threats without an order
 * @param manual mounts that engage only when ordered
 */
public record PointDefenseModeCounts(int off, int auto, int manual) {

    /** A ship with no operational point-defense mount. */
    public static final PointDefenseModeCounts NONE = new PointDefenseModeCounts(0, 0, 0);

    public PointDefenseModeCounts {
        requireNonNegative(off, "off");
        requireNonNegative(auto, "auto");
        requireNonNegative(manual, "manual");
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
     * How many operational mounts the ship has, whatever their mode.
     *
     * @return the sum of the three counts
     */
    public int total() {
        return off + auto + manual;
    }

    private static void requireNonNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative, got " + value);
        }
    }
}
