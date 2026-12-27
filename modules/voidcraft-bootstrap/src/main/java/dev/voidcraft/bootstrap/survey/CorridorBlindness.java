package dev.voidcraft.bootstrap.survey;

import dev.voidcraft.bootstrap.warp.WarpRuntime;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Where no sensor reads or is read (plan 8.4, ADR-0184 D7): the warp corridor's whole grid of slots, with half a
 * slot of margin round it. Subspace is no place a sensor works: a hull in transit is heard by nobody, and hears
 * nobody. Applied to the space dimension's coordinates, where the corridor is.
 */
public final class CorridorBlindness {

    private static final double MARGIN = WarpRuntime.SLOT_SPACING / 2;
    private static final double SPAN = (WarpRuntime.SLOTS_PER_ROW - 1) * WarpRuntime.SLOT_SPACING;

    private CorridorBlindness() {
    }

    /**
     * @param point a world position
     * @return whether it lies in the corridor
     */
    public static boolean contains(WorldPoint point) {
        Objects.requireNonNull(point, "point");
        return point.x() >= WarpRuntime.CORRIDOR_X - MARGIN && point.x() <= WarpRuntime.CORRIDOR_X + SPAN + MARGIN
                && point.z() >= WarpRuntime.CORRIDOR_Z - MARGIN
                && point.z() <= WarpRuntime.CORRIDOR_Z + SPAN + MARGIN;
    }
}
