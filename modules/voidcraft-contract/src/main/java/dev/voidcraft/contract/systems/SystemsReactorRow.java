package dev.voidcraft.contract.systems;

import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One reactor's committed thermal state.
 *
 * @param cell the ship-local cell of the reactor core
 * @param mode its operating mode
 * @param ceilingWatts the output it is currently permitted, rounded to three significant figures
 * @param utilizedPermille the output it delivered against that ceiling, in
 *     {@link ShipSystemsProjection#DISPLAY_STEP_PERMILLE} steps
 * @param heatPermille its heat against the damage threshold, in
 *     {@link ShipSystemsProjection#DISPLAY_STEP_PERMILLE} steps, up to
 *     {@link ShipSystemsProjection#MAXIMUM_HEAT_PERMILLE}
 * @param alarm its thermal alarm level
 */
public record SystemsReactorRow(
        BlockCell cell,
        ReactorMode mode,
        int ceilingWatts,
        int utilizedPermille,
        int heatPermille,
        ThermalAlarmLevel alarm) {

    public SystemsReactorRow {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(alarm, "alarm");
        ShipSystemsProjection.requireRange(ceilingWatts, 0, Integer.MAX_VALUE, "ceilingWatts");
        ShipSystemsProjection.requirePermille(utilizedPermille, "utilizedPermille");
        ShipSystemsProjection.requireRange(
                heatPermille, 0, ShipSystemsProjection.MAXIMUM_HEAT_PERMILLE, "heatPermille");
    }
}
