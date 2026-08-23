package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;

/**
 * Bounded cell-to-compartment resolution for entities and targeted queries.
 *
 * <p>Implementations answer from immutable per-region tables, so one lookup costs one region
 * probe rather than a flood fill, and a published view stays valid however the live grid moves
 * on. Exterior air, connector cells, solids, and unstored space all answer empty: only interior
 * members belong to a compartment.
 */
public interface CompartmentLookup {

    /**
     * The compartment a cell belongs to.
     *
     * @param cell the ship-local cell
     * @return the interior compartment, or empty when the cell is not a member
     */
    Optional<CompartmentId> compartmentAt(BlockCell cell);

    /** A lookup that knows no members. */
    static CompartmentLookup empty() {
        return cell -> Optional.empty();
    }
}
