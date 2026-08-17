package dev.voidcraft.model.space;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One ship's move between sectors, as an immutable record of where it is in the transaction
 * (ADR-0025 D7).
 *
 * <p>Every field a recovery needs is here, so a reload can resume from the persisted record alone:
 * which hull, where from, where to, where it arrives, how far the transaction got, and when the
 * stage was entered. Nothing is derived from a live engine object, because the point of the record
 * is to survive the engine going away.
 *
 * @param id the transition's identity
 * @param ship the hull being moved
 * @param from the sector that reserved the departure
 * @param to the sector that reserved the arrival
 * @param arrival the world point the ship is placed at on commit
 * @param stage how far the transaction has got
 * @param stagedAt the tick this stage was entered
 */
public record SpaceTransition(
        TransitionId id,
        ShipKey ship,
        SectorIndex from,
        SectorIndex to,
        WorldPoint arrival,
        TransitionStage stage,
        TickStamp stagedAt) {

    public SpaceTransition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(arrival, "arrival");
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(stagedAt, "stagedAt");
        if (from.equals(to)) {
            throw new IllegalArgumentException(
                    "a transition must change sector, got " + from + " twice");
        }
    }

    /**
     * The same transition at a later stage.
     *
     * @param next the stage to move to
     * @param at the tick the stage is entered
     * @return the advanced record
     * @throws IllegalArgumentException when the stage machine does not permit the move; callers
     *     that need a fault rather than a throw check {@link TransitionStage#canAdvanceTo} first,
     *     and the pipeline does
     */
    public SpaceTransition advancedTo(TransitionStage next, TickStamp at) {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(at, "at");
        if (!stage.canAdvanceTo(next)) {
            throw new IllegalArgumentException(
                    "transition " + id + " cannot move from " + stage + " to " + next);
        }
        return new SpaceTransition(id, ship, from, to, arrival, next, at);
    }
}
