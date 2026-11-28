package dev.voidcraft.contract.systems;

import dev.voidcraft.model.component.ComponentGrade;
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
 * @param grade its component class (ADR-0070, ADR-0174), so every console can name it without a UI literal
 */
public record SystemsComponentRow(
        int type,
        BlockCell cell,
        int healthPermille,
        ComponentOperatingState state,
        Optional<SystemsPowerFeed> power,
        ComponentGrade grade) {

    public SystemsComponentRow {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(power, "power");
        ShipSystemsProjection.requireRange(type, 0, ShipSystemsProjection.MAXIMUM_TYPES - 1, "type");
        ShipSystemsProjection.requirePermille(healthPermille, "healthPermille");
    }

    /**
     * A standard component's row, as every row was before classes crossed this wire.
     *
     * @param type the component's type index
     * @param cell its cell
     * @param healthPermille its health
     * @param state its operating state
     * @param power its feed
     */
    public SystemsComponentRow(int type, BlockCell cell, int healthPermille, ComponentOperatingState state,
            Optional<SystemsPowerFeed> power) {
        this(type, cell, healthPermille, state, power, ComponentGrade.STANDARD);
    }
}
