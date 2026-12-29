package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.warp.Warp;
import java.util.HashSet;
import java.util.Set;

/**
 * Who is shown a far hull, and what a stealthed hull's saved shape must say (ADR-0182 decisions 2 and 7). Pure:
 * {@code FarHullRuntime} reads the stealth fields, the warp drives and where everybody is, and asks this.
 */
public final class FarHullSight {

    private FarHullSight() {
    }

    /**
     * One hull as one viewer would see her.
     *
     * @param active whether the engine has her loaded (else she is dormant, drawn from her saved shape)
     * @param hiddenFromViewer whether her stealth field hides her from this viewer now (false when they are aboard)
     * @param savedStealthed whether her saved shape was stamped stealthed, or she is stealthed now
     * @param away whether she is away in warp ({@link #awayInWarp}) or in the corridor's sector
     */
    public record Hull(boolean active, boolean hiddenFromViewer, boolean savedStealthed, boolean away) { }

    /**
     * @param hull the hull
     * @param viewerInCorridor whether the viewer is in the corridor's sector, where nothing of ordinary space is seen
     * @return whether she is withheld from the viewer: never sent, and taken off a client that has her
     */
    public static boolean hidden(Hull hull, boolean viewerInCorridor) {
        if (viewerInCorridor || hull.away()) {
            return true;
        }
        return hull.active() ? hull.hiddenFromViewer() : hull.savedStealthed();
    }

    /**
     * @param state her drive's state
     * @return whether she has left where she was: from the snap until she is placed, and while recovery cannot yet
     *     say where she is. During her spin-up ({@code ENGAGING}) she is still where she was and is still seen.
     */
    public static boolean awayInWarp(Warp.State state) {
        return switch (state) {
            case TRANSIT, DROPPING_OUT, ARRIVING, RECOVERING, QUARANTINED -> true;
            default -> false;
        };
    }

    /** What to do with a stealthed hull's saved shape. */
    public enum Keep {
        /** Nothing: she is in plain sight, or her file was already told. */
        NOTHING,
        /** Save her held shape, restamped stealthed. */
        WRITE_SHAPE,
        /** Delete her file: no shape is held, so the one on disk may be one saved in plain sight. */
        DELETE_FILE
    }

    /**
     * Remembers which stealthed active hulls have had their file told, so a hull that stays cloaked is not rewritten
     * every pass. Bounded by the active hulls ({@link #retainOnly}). Not thread-safe.
     */
    public static final class Keeper {
        private final Set<Long> kept = new HashSet<>();

        /**
         * @param id her engine id
         * @param stealthed whether her stealth field hides her from somebody aboard no ship
         * @param shapeHeld whether her shape is held in memory
         * @return what to do with her file; when it is not {@link Keep#NOTHING}, call {@link #submitted} once the work
         *     is queued, or it is asked for again
         */
        public Keep decide(long id, boolean stealthed, boolean shapeHeld) {
            if (!stealthed) {
                kept.remove(id);
                return Keep.NOTHING;
            }
            if (kept.contains(id)) {
                return Keep.NOTHING;
            }
            return shapeHeld ? Keep.WRITE_SHAPE : Keep.DELETE_FILE;
        }

        /** @param id a hull whose file work was queued */
        public void submitted(long id) {
            kept.add(id);
        }

        /** @param active the active hulls' engine ids; every other is forgotten */
        public void retainOnly(Set<Long> active) {
            kept.retainAll(active);
        }

        /** @return whether her file has been told */
        public boolean kept(long id) {
            return kept.contains(id);
        }
    }
}
