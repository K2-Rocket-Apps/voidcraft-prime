package dev.voidcraft.model.atmosphere;

/**
 * The per-compartment figures pressure simulation needs without touching a single air cell.
 *
 * <p>This is Issue #27's contract to Issue #29: volume and boundary are maintained by the
 * topology engines as compartments change, so a flow tick reads compartments and connections and
 * never iterates members. Member lookup for entities goes through
 * {@link CompartmentPublishedView#lookup()} instead.
 *
 * @param volumeCells member cell count; one cell is one cubic metre
 * @param boundaryFaces member faces that touch anything other than the same compartment's air
 * @param breached whether any open connection reaches vacuum
 */
public record CompartmentAggregates(int volumeCells, int boundaryFaces, boolean breached) {

    public CompartmentAggregates {
        if (volumeCells <= 0) {
            throw new IllegalArgumentException("volume must be positive, got " + volumeCells);
        }
        if (boundaryFaces < 0) {
            throw new IllegalArgumentException(
                    "boundary faces must not be negative, got " + boundaryFaces);
        }
    }
}
