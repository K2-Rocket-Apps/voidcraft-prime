package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One compartment's gas, stored the only way it can survive a reload.
 *
 * <p>ADR-0032 D5 made the rebinding key the compartment's anchor cell plus volume rather than its
 * {@link CompartmentId}, because ids are session-stable and topology is rebuilt from authored blocks
 * on load — the room comes back, its id does not. So this record names the anchor, and a load
 * resolves it with one {@link CompartmentLookup} probe against the freshly built view.
 *
 * <p>The volume travels with it for two reasons: a room whose walls moved while the server was down
 * should have its density preserved rather than its pressure, and a split needs a proportion to
 * divide by. Neither is derivable from the anchor alone.
 *
 * @param anchorCell the ship-local cell that identifies the compartment
 * @param volumeCells the compartment's volume when the record was written, positive
 * @param gas what it held
 */
public record CompartmentGasRecord(BlockCell anchorCell, int volumeCells, CompartmentAtmosphere gas) {

    public CompartmentGasRecord {
        Objects.requireNonNull(anchorCell, "anchorCell");
        Objects.requireNonNull(gas, "gas");
        if (volumeCells <= 0) {
            throw new IllegalArgumentException("volume must be positive, got " + volumeCells);
        }
    }
}
