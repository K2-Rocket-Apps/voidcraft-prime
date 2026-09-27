package dev.voidcraft.contract.systems;

import dev.voidcraft.model.space.BlockRegion;
import java.util.Objects;
import java.util.Optional;

/**
 * One sealed compartment's atmosphere, and the box of cells it fills.
 *
 * @param id the compartment's id in the published topology
 * @param bounds the ship-local box enclosing every cell of the compartment, when the projector
 *     measured it inside its budget
 * @param volumeCells how many cells the compartment holds
 * @param pressurePascals its pressure, rounded to {@link ShipSystemsProjection#PRESSURE_STEP_PASCALS}
 * @param oxygenPermille its oxygen fraction, in {@link ShipSystemsProjection#OXYGEN_STEP_PERMILLE} steps
 * @param breached whether it is open to vacuum
 * @param lifeSupportStarved whether a life-support unit serving it went unfed
 */
public record SystemsCompartmentRow(
        long id,
        Optional<BlockRegion> bounds,
        int volumeCells,
        int pressurePascals,
        int oxygenPermille,
        boolean breached,
        boolean lifeSupportStarved) {

    public SystemsCompartmentRow {
        Objects.requireNonNull(bounds, "bounds");
        if (id <= 0L) {
            throw new IllegalArgumentException("compartment id must be positive, got " + id);
        }
        ShipSystemsProjection.requireRange(volumeCells, 1, Integer.MAX_VALUE, "volumeCells");
        ShipSystemsProjection.requireRange(
                pressurePascals, 0, ShipSystemsProjection.MAXIMUM_PRESSURE_PASCALS, "pressurePascals");
        ShipSystemsProjection.requirePermille(oxygenPermille, "oxygenPermille");
    }
}
