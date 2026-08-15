package dev.voidcraft.domain.station;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;

/**
 * Where an operator is, in ship-local block space, for the physical-context check.
 *
 * <p>Ship-local and not world space on purpose: a station is welded to a cell, the ship moves, and
 * comparing a world position against a cell would drift the moment the ship rotated. The adapter
 * that holds the world transform is the only thing able to answer this, and it answers in the same
 * space the station was bound in.
 *
 * <p>An empty answer means "not on this ship, or not locatable", which stage 7 treats as
 * {@code WRONG_CONTEXT} for a physical session. It is never treated as "close enough".
 */
@FunctionalInterface
public interface OperatorLocator {

    /**
     * The operator's ship-local cell.
     *
     * @param actor the resolved actor
     * @param ship the ship whose local space the answer must be in
     * @return the cell, or empty when the actor is not aboard
     */
    Optional<BlockCell> cellOf(ActorKey actor, ShipKey ship);
}
