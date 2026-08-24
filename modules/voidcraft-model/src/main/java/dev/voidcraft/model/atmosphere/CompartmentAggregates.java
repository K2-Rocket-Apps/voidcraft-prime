package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * The per-compartment figures pressure simulation needs without touching a single air cell.
 *
 * <p>This is Issue #27's contract to Issue #29: volume and boundary are maintained by the
 * topology engines as compartments change, so a flow tick reads compartments and connections and
 * never iterates members. Member lookup for entities goes through
 * {@link CompartmentPublishedView#lookup()} instead.
 *
 * <p>The anchor is the other half of that contract. ADR-0032 D5 fixed the durable rebinding key for
 * Issue #29's gas state as the compartment's <b>anchor cell plus volume</b> rather than its
 * {@link CompartmentId}, because ids are session-stable but do not survive a reload. Both engines
 * already maintained an anchor to drive {@code ContinuityPolicy}; publishing it is what lets a
 * reloaded ship, or a ship whose topology just changed under it, find which room a stored parcel of
 * gas belongs to with one {@link CompartmentLookup} probe instead of a member walk.
 *
 * @param volumeCells member cell count; one cell is one cubic metre
 * @param boundaryFaces member faces that touch anything other than the same compartment's air
 * @param breached whether any open connection reaches vacuum
 * @param anchorCell a member cell that identifies this compartment across id changes and reloads
 */
public record CompartmentAggregates(
        int volumeCells, int boundaryFaces, boolean breached, BlockCell anchorCell) {

    public CompartmentAggregates {
        Objects.requireNonNull(anchorCell, "anchorCell");
        if (volumeCells <= 0) {
            throw new IllegalArgumentException("volume must be positive, got " + volumeCells);
        }
        if (boundaryFaces < 0) {
            throw new IllegalArgumentException(
                    "boundary faces must not be negative, got " + boundaryFaces);
        }
    }
}
