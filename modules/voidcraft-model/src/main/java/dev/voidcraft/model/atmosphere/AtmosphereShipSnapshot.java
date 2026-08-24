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
 * <p>ADR-0034 D6 adds the second durable thing, and it is durable for the mirror-image reason:
 * gas is not derived from blocks at all. A room's pressure and oxygen are the accumulated result of
 * every breach, door cycle, and life-support tick the ship has lived through, and no amount of
 * re-reading the hull recovers them. They are stored as {@link CompartmentGasRecord}s keyed by
 * anchor cell rather than by compartment id, because ids do not survive a rebuild and anchors do.
 *
 * @param ship the ship
 * @param breaches the ship-local cells damage minted as hull openings, in mint order
 * @param gas one record per compartment that held gas when the snapshot was taken
 */
public record AtmosphereShipSnapshot(
        ShipKey ship, List<BlockCell> breaches, List<CompartmentGasRecord> gas) {

    public AtmosphereShipSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(breaches, "breaches");
        Objects.requireNonNull(gas, "gas");
        breaches = List.copyOf(breaches);
        for (BlockCell cell : breaches) {
            Objects.requireNonNull(cell, "cell");
        }
        gas = List.copyOf(gas);
        for (CompartmentGasRecord record : gas) {
            Objects.requireNonNull(record, "record");
        }
    }

    /** A ship with no breaches and no stored gas at all. */
    public static AtmosphereShipSnapshot empty(ShipKey ship) {
        return new AtmosphereShipSnapshot(ship, List.of(), List.of());
    }

    /**
     * A ship's breaches with no gas section: what a schema-1 file decodes to.
     *
     * @param ship the ship
     * @param breaches the durable breach cells
     * @return the snapshot
     */
    public static AtmosphereShipSnapshot ofBreaches(ShipKey ship, List<BlockCell> breaches) {
        return new AtmosphereShipSnapshot(ship, breaches, List.of());
    }

    /** Whether this ship has nothing durable to store. */
    public boolean isEmpty() {
        return breaches.isEmpty() && gas.isEmpty();
    }
}
