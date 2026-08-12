package dev.voidcraft.domain.ship;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * "Is this actor close enough to that station to operate it?"
 *
 * <p>ADR-0002 requires this issue to define a proximity port so that command validation stage 7
 * does not need a Minecraft position. The query is expressed entirely in ship-local terms — an
 * actor identity, a ship incarnation, and a block cell — so the validation stage never learns where
 * anybody is, only whether they are near enough.
 *
 * @param actor the resolved actor, never a claim from a wire envelope
 * @param ship the incarnation the station belongs to
 * @param station the station's ship-local cell
 * @param radiusMetres how close counts, in metres; positive and finite
 */
public record ProximityQuery(ActorKey actor, ShipHandle ship, BlockCell station, double radiusMetres) {

    public ProximityQuery {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(station, "station");
        if (!Double.isFinite(radiusMetres) || radiusMetres <= 0.0) {
            throw new IllegalArgumentException("proximity radius must be finite and positive, got " + radiusMetres);
        }
    }
}
