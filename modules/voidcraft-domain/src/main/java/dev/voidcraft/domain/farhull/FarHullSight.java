package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.warp.Warp;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
        return hidden(hull, viewerInCorridor, false);
    }

    /**
     * @param hull the hull
     * @param viewerInCorridor whether the viewer is in the corridor's sector
     * @param shownInBreach whether a break-in shows her to this viewer ({@link #shownInBreach}): then neither the
     *     corridor nor her being away in warp withholds her, and only her stealth field does
     * @return whether she is withheld from the viewer
     */
    public static boolean hidden(Hull hull, boolean viewerInCorridor, boolean shownInBreach) {
        if (!shownInBreach && (viewerInCorridor || hull.away())) {
            return true;
        }
        return hull.active() ? hull.hiddenFromViewer() : hull.savedStealthed();
    }

    /** How long after the tear the ships of a break-in are still shown, ticks: while their chunks come in. */
    public static final int AFTER_TEAR_TICKS = 200;
    /** How long after she got away the ships are still shown, ticks: the 6 s the picture of her going plays. */
    public static final int AWAY_TICKS = 120;

    /**
     * One break-in into a bubble (ADR-0187), by engine id.
     *
     * @param chaser her who breaks in
     * @param host the ship whose bubble she breaks into; while she closes, the ship she chases
     * @param mates every other ship already in his bubble
     * @param stage how far it has got
     * @param tornAt the tick the wall ripped, or -1 while it has not; for {@link Warp.BreachStage#GOT_AWAY}, the tick
     *     she got away
     * @param sameWarp whether both are still in the warps it began in
     */
    public record BreakIn(long chaser, long host, Set<Long> mates, Warp.BreachStage stage, long tornAt,
            boolean sameWarp) {
        public BreakIn {
            mates = Set.copyOf(mates);
        }
    }

    /**
     * What the break-ins show this tick (ADR-0187), for the far hulls.
     *
     * @param shown the ships each player is shown, by engine id
     * @param ticksToTear for each ship shown, the ticks to the soonest tear of a break-in she is in (negative once it
     *     is past), for the server's log; a ship whose tear is not known is not in it
     */
    public record BreachView(Map<UUID, Set<Long>> shown, Map<Long, Long> ticksToTear) {
        /** Nothing shown. */
        public static final BreachView NONE = new BreachView(Map.of(), Map.of());

        public BreachView {
            shown = Map.copyOf(shown);
            ticksToTear = Map.copyOf(ticksToTear);
        }
    }

    /**
     * @param breakIn the break-in
     * @param now this tick
     * @return whether its ships are still shown: it has not failed, both are in that warp, and it is not
     *     {@value #AFTER_TEAR_TICKS} ticks past the tear, or {@value #AWAY_TICKS} past her getting away
     */
    public static boolean open(BreakIn breakIn, long now) {
        if (breakIn.stage() == Warp.BreachStage.GOT_AWAY) {
            return breakIn.sameWarp() && now - breakIn.tornAt() <= AWAY_TICKS;
        }
        return breakIn.sameWarp() && breakIn.stage() != Warp.BreachStage.FAILED
                && (breakIn.tornAt() < 0 || now - breakIn.tornAt() <= AFTER_TEAR_TICKS);
    }

    /**
     * The one exception to the corridor's blindness (ADR-0187): the ships of a break-in are shown to each other's
     * crews, so the picture of her leaning on the wall and coming through has them to draw, and nothing else of the
     * corridor is. From her CLOSING, the Movie's 17 s before the tear, her crew are shown the host and his mates (the
     * other chasers of her tear among them), and theirs her; who of them was told is the runtime's to say.
     *
     * @param breakIn the break-in
     * @param own the ship the viewer is aboard
     * @param now this tick
     * @return the ships the viewer is shown for it; empty for everybody else
     */
    public static Set<Long> shownInBreach(BreakIn breakIn, long own, long now) {
        if (!open(breakIn, now)) {
            return Set.of();
        }
        if (own == breakIn.chaser()) {
            Set<Long> shown = new HashSet<>(breakIn.mates());
            shown.add(breakIn.host());
            shown.remove(own);
            return Set.copyOf(shown);
        }
        return own == breakIn.host() || breakIn.mates().contains(own) ? Set.of(breakIn.chaser()) : Set.of();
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
