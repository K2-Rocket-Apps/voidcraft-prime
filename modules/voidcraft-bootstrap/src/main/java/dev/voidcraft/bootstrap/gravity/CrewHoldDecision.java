package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.application.gravity.CrewGravityService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Issue #513: from one evaluation of one player to the ship whose field holds them now, and, when it lets
 * them go, why.
 *
 * <p>A frame or a deck that could not be read this tick is not a release. While a hold is in place it is kept
 * through {@value #UNKNOWN_GRACE_EVALUATIONS} such evaluations in a row (about a second), and only after them
 * let go as {@link Release#UNREADABLE}: a ship that never becomes readable again does not hold anyone for ever.
 * Every other answer is acted on at once, so walking off her, a dead generator, a destroyed floor or a ship
 * that left the loaded set release on the evaluation that sees it.
 *
 * <p>Server-thread confined. One entry per player in a transient streak at most, pruned with the online set.
 */
final class CrewHoldDecision {

    /** How many evaluations in a row a hold survives frames or decks that could not be read. */
    static final int UNKNOWN_GRACE_EVALUATIONS = 10;

    /** Why a held player was let go. */
    enum Release {
        /** Spectating, riding, asleep or gliding: nothing about the field. */
        PLAYER_STATE,
        /** Their world position is aboard no active ship, and their client sent no fresh place in her frame. */
        NOT_ABOARD,
        /** The ship that held them is no longer an active ship. */
        SHIP_GONE,
        /** No live field reaches their feet. */
        NO_FIELD,
        /** Nothing solid is under their feet. */
        NO_DECK,
        /** Her frame or deck could not be read for longer than the grace. */
        UNREADABLE,
        /** Their field now is another ship's. */
        OTHER_SHIP
    }

    /**
     * What one evaluation found.
     *
     * @param ship the engine id of the ship judged, empty when none was found to judge
     * @param verdict the field's answer there, empty when no ship was judged
     * @param withoutShip why no ship was judged, when none was
     */
    record Evaluation(Optional<Long> ship, Optional<CrewGravityService.Verdict> verdict, Release withoutShip) {

        Evaluation {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(verdict, "verdict");
            Objects.requireNonNull(withoutShip, "withoutShip");
            if (ship.isPresent() != verdict.isPresent()) {
                throw new IllegalArgumentException("a judged ship has a verdict, and only a judged ship");
            }
        }

        static Evaluation judged(long ship, CrewGravityService.Verdict verdict) {
            return new Evaluation(Optional.of(ship), Optional.of(verdict), Release.NOT_ABOARD);
        }

        /** Missing client pose is unknown, while live power and floor failures remain decisive. */
        static Evaluation awaitingPose(long ship, CrewGravityService.Verdict atLastFeet) {
            return judged(ship, atLastFeet.held() ? CrewGravityService.Verdict.FRAME_UNAVAILABLE : atLastFeet);
        }

        /**
         * Somebody no field holds yet, near more than one ship: the smallest whose field holds them has them, so a
         * parked shuttle without a generator does not hide the deck they stand on. A smaller one that cannot be read
         * yet is waited for.
         *
         * @param tightestFirst what each ship around them answers, the smallest ship first
         * @return the answer to act on, empty when no ship is around them
         */
        static Optional<Evaluation> nearShips(List<Evaluation> tightestFirst) {
            return tightestFirst.stream()
                    .filter(one -> one.verdict().filter(verdict -> verdict.held() || verdict.transientUnknown())
                            .isPresent())
                    .findFirst().or(() -> tightestFirst.stream().findFirst());
        }

        static Evaluation none(Release why) {
            return new Evaluation(Optional.empty(), Optional.empty(), why);
        }
    }

    /**
     * The decision.
     *
     * @param holding the ship whose field holds them now, empty when none does
     * @param release why a hold in place before is let go now, empty when it is kept or there was none
     * @param graced whether a hold was kept only by the grace
     */
    record Outcome(Optional<Long> holding, Optional<Release> release, boolean graced) {
    }

    private final Map<UUID, Integer> unknownStreak = new HashMap<>();

    /**
     * @param player the player
     * @param told the ship their client was last told holds them
     * @param evaluation what this evaluation found
     * @return the decision
     */
    Outcome decide(UUID player, Optional<Long> told, Evaluation evaluation) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(told, "told");
        Objects.requireNonNull(evaluation, "evaluation");
        if (evaluation.ship().isEmpty()) {
            unknownStreak.remove(player);
            return released(told, evaluation.withoutShip());
        }
        long ship = evaluation.ship().get();
        CrewGravityService.Verdict verdict = evaluation.verdict().orElseThrow();
        if (verdict.held()) {
            unknownStreak.remove(player);
            return new Outcome(Optional.of(ship), Optional.empty(), false);
        }
        if (verdict.transientUnknown() && told.isPresent() && told.get() == ship) {
            int streak = unknownStreak.merge(player, 1, Integer::sum);
            if (streak <= UNKNOWN_GRACE_EVALUATIONS) {
                return new Outcome(told, Optional.empty(), true);
            }
            unknownStreak.remove(player);
            return released(told, Release.UNREADABLE);
        }
        unknownStreak.remove(player);
        Release why = switch (verdict) {
            case NO_FIELD -> Release.NO_FIELD;
            case NO_DECK -> Release.NO_DECK;
            default -> Release.UNREADABLE;
        };
        if (told.isPresent() && told.get() != ship) {
            why = Release.OTHER_SHIP;
        }
        return released(told, why);
    }

    /**
     * Whether somebody the server has just put at a point of a ship is held there. A ship that held them, and that
     * nothing can be read of yet, still does: a warp moves her and her crew in one tick, and her power is worked out
     * again in the next (ADR-0171 Amendment 8). {@link #decide} lets them go if it never is.
     *
     * @param told the ship their client was last told holds them
     * @param ship the engine id of the ship they were put aboard
     * @param there what her field says at that point
     */
    static boolean placed(Optional<Long> told, long ship, CrewGravityService.Verdict there) {
        return there.held() || there.transientUnknown() && told.isPresent() && told.get() == ship;
    }

    private static Outcome released(Optional<Long> told, Release why) {
        return new Outcome(Optional.empty(), told.isPresent() ? Optional.of(why) : Optional.empty(), false);
    }

    /** @param online the players online now */
    void retain(Set<UUID> online) {
        unknownStreak.keySet().retainAll(online);
    }

    /** @param player a player who left */
    void forget(UUID player) {
        unknownStreak.remove(player);
    }
}
