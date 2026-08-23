package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;

/**
 * The only compartment state that is durable: one ship's breach cells.
 *
 * <p>ADR-0032 persists nothing derived. Compartment membership, boundaries, volumes,
 * connections, and ids are all reconstructed from authored blocks on load, and a rebuild produces
 * an identical fingerprint under fresh ids. A breach is the exception, and it is the exception for
 * a precise reason: a hull cell that damage emptied is, in the world, indistinguishable from a
 * cell that was always empty. Without this record a server restart would silently convert every
 * breached room into open exterior, because the blocks alone cannot say a hole was blown rather
 * than built.
 *
 * <p>The cells are a claim, not a mutation. On load they are staged and only become breaches
 * again where the rebuilt mirror finds the cell empty: a hull repaired while the ship was
 * unloaded drops its breach instead of punching a hole in a wall that is physically there.
 *
 * @param ship the ship
 * @param breaches the ship-local cells damage minted as hull openings, in mint order
 */
public record AtmosphereShipSnapshot(ShipKey ship, List<BlockCell> breaches) {

    public AtmosphereShipSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(breaches, "breaches");
        breaches = List.copyOf(breaches);
        for (BlockCell cell : breaches) {
            Objects.requireNonNull(cell, "cell");
        }
    }

    /** A ship with no breaches at all. */
    public static AtmosphereShipSnapshot empty(ShipKey ship) {
        return new AtmosphereShipSnapshot(ship, List.of());
    }

    /** Whether this ship has nothing durable to store. */
    public boolean isEmpty() {
        return breaches.isEmpty();
    }
}
