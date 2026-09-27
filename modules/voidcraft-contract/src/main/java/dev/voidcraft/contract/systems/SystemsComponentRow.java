package dev.voidcraft.contract.systems;

import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * One installed component as the Captain's systems display shows it: what it is, where it sits in
 * the hull, how badly it is hurt, and whether it is fed.
 *
 * @param type the component's type, as an index into {@link ShipSystemsProjection#types()}
 * @param cell the ship-local cell the component occupies
 * @param healthPermille its remaining health, in {@link ShipSystemsProjection#HEALTH_STEP_PERMILLE}
 *     steps, and never zero for a component that is still intact
 * @param state its committed operating state
 * @param power how the publishing tick's allocation fed it, when the allocation names it
 */
public record SystemsComponentRow(
        int type,
        BlockCell cell,
        int healthPermille,
        ComponentOperatingState state,
        Optional<SystemsPowerFeed> power) {

    public SystemsComponentRow {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(power, "power");
        ShipSystemsProjection.requireRange(type, 0, ShipSystemsProjection.MAXIMUM_TYPES - 1, "type");
        ShipSystemsProjection.requirePermille(healthPermille, "healthPermille");
    }
}
