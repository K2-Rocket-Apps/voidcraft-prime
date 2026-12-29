package dev.voidcraft.adapter.vs;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ships that have just jumped, whose watchers keep them a moment longer.
 *
 * <p>Valkyrien Skies takes a ship away from every player further from her than its unload distance, on the tick after
 * she is moved there. Whoever watches a ship go to warp then loses her hull at the moment of the jump, before she has
 * been seen to go. While a ship is held here her chunks are not taken from them; the engine asks again each tick, and
 * is let do it once the time is up.
 *
 * <p>The server thread's; no Valkyrien Skies type appears here.
 */
public final class VsDepartureWatch {

    /**
     * Long enough for the longest going there is to be seen, by someone who left her at the last moment: a transwarp's
     * is put back 3.0 s before her snap for them ({@code WarpSightings.lastLook}), and she is drawn for 0.2 s after
     * it. The hold is begun when she is moved and again when her going is announced, so this counts from the
     * announcement, and leaves 1.8 s for it to reach a slow client. One length for every way she goes: an ordinary
     * warp's going is shorter, and is held as long (review, 2026-12-28).
     */
    static final long HELD_NANOS = 5_000_000_000L;

    private static final Map<Long, Long> UNTIL = new ConcurrentHashMap<>();

    private VsDepartureWatch() {
    }

    /**
     * She is about to jump.
     *
     * @param engineId her engine id
     */
    public static void departing(long engineId) {
        departing(engineId, System.nanoTime());
    }

    static void departing(long engineId, long now) {
        UNTIL.put(engineId, now + HELD_NANOS);
    }

    /** @return whether any ship is held now */
    public static boolean any() {
        if (UNTIL.isEmpty()) {
            return false;
        }
        long now = System.nanoTime();
        UNTIL.values().removeIf(until -> now - until >= 0);
        return !UNTIL.isEmpty();
    }

    /**
     * @param engineId a ship's engine id
     * @return whether her watchers keep her for now
     */
    public static boolean holds(long engineId) {
        return holds(engineId, System.nanoTime());
    }

    static boolean holds(long engineId, long now) {
        Long until = UNTIL.get(engineId);
        return until != null && now - until < 0;
    }
}
