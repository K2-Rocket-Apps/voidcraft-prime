package dev.voidcraft.bootstrap.survey;

import dev.voidcraft.bootstrap.warp.WarpRuntime;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.OptionalInt;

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

    /**
     * The master plan's rule: the corridor stays blind to every sensor, except between ships in one bubble (ADR-0187:
     * bubble mates sense and fight each other). A bubble is one corridor slot, its host, his guests out to the edge
     * and his formation, all well inside half a slot of its point, so two places are mates when they lie in one slot.
     *
     * @param observer where a sensor looks from
     * @param seen where what it might see is
     * @return whether the corridor stands between them: one is in it and the other is not in the same slot
     */
    public static boolean separates(WorldPoint observer, WorldPoint seen) {
        OptionalInt from = slotOf(observer);
        OptionalInt to = slotOf(seen);
        if (from.isEmpty() && to.isEmpty()) {
            return false;
        }
        return from.isEmpty() || to.isEmpty() || from.getAsInt() != to.getAsInt();
    }

    /**
     * @param point a world position
     * @return the corridor slot it lies in, when it lies in the corridor
     */
    public static OptionalInt slotOf(WorldPoint point) {
        if (!contains(point)) {
            return OptionalInt.empty();
        }
        long column = clamp(Math.round((point.x() - WarpRuntime.CORRIDOR_X) / WarpRuntime.SLOT_SPACING));
        long row = clamp(Math.round((point.z() - WarpRuntime.CORRIDOR_Z) / WarpRuntime.SLOT_SPACING));
        return OptionalInt.of((int) (row * WarpRuntime.SLOTS_PER_ROW + column));
    }

    private static long clamp(long index) {
        return Math.max(0, Math.min(WarpRuntime.SLOTS_PER_ROW - 1, index));
    }
}
