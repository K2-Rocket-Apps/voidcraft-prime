package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * One of this hull's own point-defense mounts: how it is set and whether it is engaging.
 *
 * <p>{@code engaging} is read from the mount's own cycle: a mount that fired starts a cooldown, so
 * a mount still inside one engaged within the last {@code PointDefenseTuning.cooldownTicks} ticks.
 * That is the whole of what the committed state says about engagement, and deliberately nothing
 * about what was engaged — a readout that named the round would be a threat feed nothing on this
 * console is entitled to.
 *
 * @param slot the mount's position in this hull's point-defense order, starting at one
 * @param mode how the mount is set
 * @param operational whether the mount can engage at all
 * @param engaging whether the mount engaged within its last cycle
 * @param power what the power network did for this mount this tick
 * @param alarm the mount's thermal alarm level
 * @param heatPermille heat over the tripping threshold, 0 to {@link TacticalReadinessProjection#MAXIMUM_HEAT_PERMILLE}
 * @param grade the mount's class (Issue #271); a light mount has no manual mode
 */
public record PointDefenseMountReadiness(
        int slot,
        PointDefenseMode mode,
        boolean operational,
        boolean engaging,
        PowerFeed power,
        ThermalAlarmLevel alarm,
        int heatPermille,
        ComponentGrade grade) {

    public PointDefenseMountReadiness {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(alarm, "alarm");
        Objects.requireNonNull(grade, "grade");
        TacticalReadinessProjection.requireSlot(slot);
        TacticalReadinessProjection.requireHeat(heatPermille);
    }

    /**
     * A standard mount's row, as a pre-class report described it. Kept for fixtures.
     *
     * @param slot the mount's slot
     * @param mode how it is set
     * @param operational whether it can engage
     * @param engaging whether it engaged within its last cycle
     * @param power what the network did for it
     * @param alarm its thermal alarm
     * @param heatPermille its heat
     */
    public PointDefenseMountReadiness(int slot, PointDefenseMode mode, boolean operational, boolean engaging,
            PowerFeed power, ThermalAlarmLevel alarm, int heatPermille) {
        this(slot, mode, operational, engaging, power, alarm, heatPermille, ComponentGrade.STANDARD);
    }
}
