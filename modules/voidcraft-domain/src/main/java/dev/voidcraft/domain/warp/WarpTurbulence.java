package dev.voidcraft.domain.warp;

import java.util.OptionalLong;

/**
 * When turbulence on her lane is seen, strikes and is over (the owner's order of 2026-12-29). Her crew are warned
 * {@link #WARNING_TICKS} before its first blow; its heat lands on its three blows, split between them; and it is over
 * {@link #END_TICKS} after the first, as the client's {@code TurbulenceMotion} draws it. It is placed where it was
 * planned when it fits, and moved to fit otherwise: its warning never within {@link #AFTER_SNAP_TICKS} of the snap into
 * the lane, and nothing of it left {@link #BEFORE_DROP_TICKS} before she drops out. A trip too short for that has none.
 *
 * <p>Pure; no Minecraft or engine type.
 */
public final class WarpTurbulence {

    /** How long her crew see it coming: the client's 2.4 s. */
    public static final int WARNING_TICKS = 48;
    /** The blows, ticks after the first: the client's 0, 1.75 and 3.9 s. */
    private static final int[] BLOW_TICKS = {0, 35, 78};
    /** When nothing of it is left, ticks after the first blow: the client's 7.9 s. */
    public static final int END_TICKS = 158;
    /** No warning in the first 3 s after the snap into the lane. */
    public static final int AFTER_SNAP_TICKS = 60;
    /** Nothing of it in the last 2 s before she drops out. */
    public static final int BEFORE_DROP_TICKS = 40;

    private WarpTurbulence() {
    }

    /**
     * One turbulence as it is met.
     *
     * @param warnTick the tick her crew are warned
     * @param seed its own number, which the client draws its blows' sides from
     * @param magnitude its whole heat, millionths of the coils' limit
     */
    public record Storm(long warnTick, long seed, int magnitude) {
        public Storm {
            if (magnitude < 0) {
                throw new IllegalArgumentException("a turbulence's heat is not negative, got " + magnitude);
            }
        }

        /**
         * @param index which blow, 0 to {@link #blows()} - 1
         * @return the tick it strikes
         */
        public long blowTick(int index) {
            return warnTick + WARNING_TICKS + BLOW_TICKS[index];
        }

        /** @return the tick nothing of it is left */
        public long endTick() {
            return warnTick + WARNING_TICKS + END_TICKS;
        }

        /**
         * @param index which blow
         * @return its share of the heat: a third each, the last taking what the division leaves
         */
        public int heat(int index) {
            int third = magnitude / BLOW_TICKS.length;
            return index == BLOW_TICKS.length - 1 ? magnitude - third * (BLOW_TICKS.length - 1) : third;
        }
    }

    /** @return how many blows a turbulence strikes */
    public static int blows() {
        return BLOW_TICKS.length;
    }

    /**
     * @param plannedBlow the tick its first blow was planned for (her run reaching its place on the lane)
     * @param snapTick the tick she snapped into the lane
     * @param dropTick the tick she drops out at the end of the lane
     * @return the tick her crew are warned, the plan moved as little as fits; empty when nothing fits
     */
    public static OptionalLong warnTick(long plannedBlow, long snapTick, long dropTick) {
        long earliest = snapTick + AFTER_SNAP_TICKS;
        long latest = dropTick - BEFORE_DROP_TICKS - END_TICKS - WARNING_TICKS;
        if (latest < earliest) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(Math.max(earliest, Math.min(latest, plannedBlow - WARNING_TICKS)));
    }

    /**
     * @param record a drive in transit
     * @param permille a place on her leg
     * @return the first tick {@link WarpMachine#reachedAt} says she has reached it
     */
    public static long tickAt(WarpRecord record, int permille) {
        int start = record.leg().orElseThrow().startPermille();
        long total = Math.max(1, record.transitTicks());
        if (permille <= start) {
            return record.transitStartTick();
        }
        if (permille >= 1000) {
            return record.transitStartTick() + total;
        }
        long span = 1000L - start;
        return record.transitStartTick() + ((permille - start) * total + span - 1) / span;
    }

    /**
     * @param request the warp request it is met on (a group's, so every ship of it draws the same)
     * @param id the hazard's id
     * @return its seed, the same every time
     */
    public static long seed(long request, String id) {
        long h = request * 0xC2B2AE3D27D4EB4FL + 0x165667B19E3779F9L;
        for (int i = 0; i < id.length(); i++) {
            h = (h ^ id.charAt(i)) * 0x100000001B3L;
        }
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        return h;
    }
}
