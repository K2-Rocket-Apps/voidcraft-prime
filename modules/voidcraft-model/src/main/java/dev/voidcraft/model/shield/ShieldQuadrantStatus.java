package dev.voidcraft.model.shield;

import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * One region's authoritative power picture for one tick.
 *
 * @param region the face
 * @param state the committed successor state
 * @param nominalCapacityWattTicks the emitter-derived nominal capacity this tick
 * @param operationalEmitters how many of the region's emitters were operational
 * @param demandWatts the watts the region asked the allocator for
 * @param deliveredWatts the watts actually served
 * @param worstShed the worst shed reason among the region's emitters, {@code NONE} when fully
 *     served or idle
 * @param alarmLevel the severity of the state
 * @param alarmCause the dominant condition behind the alarm
 */
public record ShieldQuadrantStatus(
        ShieldRegion region,
        ShieldRegionState state,
        int nominalCapacityWattTicks,
        int operationalEmitters,
        int demandWatts,
        int deliveredWatts,
        PowerShedReason worstShed,
        ThermalAlarmLevel alarmLevel,
        ShieldAlarmCause alarmCause,
        int collapseHeatThreshold) {

    /**
     * A status whose region's heat thresholds are the tuning's own (no supercapital or strategic emitter, or a
     * caller that predates ADR-0174); {@code collapseHeatThreshold} zero means "the tuning's".
     */
    public ShieldQuadrantStatus(
            ShieldRegion region,
            ShieldRegionState state,
            int nominalCapacityWattTicks,
            int operationalEmitters,
            int demandWatts,
            int deliveredWatts,
            PowerShedReason worstShed,
            ThermalAlarmLevel alarmLevel,
            ShieldAlarmCause alarmCause) {
        this(region, state, nominalCapacityWattTicks, operationalEmitters, demandWatts, deliveredWatts, worstShed,
                alarmLevel, alarmCause, 0);
    }

    /**
     * The heat at which this region collapses: the region's own scaled threshold when known (ADR-0174), the
     * tuning's otherwise.
     *
     * @param tuningCollapseHeat the tuning's collapse heat
     * @return the threshold, at least one
     */
    public int collapseHeat(int tuningCollapseHeat) {
        return Math.max(1, collapseHeatThreshold > 0 ? collapseHeatThreshold : tuningCollapseHeat);
    }

    public ShieldQuadrantStatus {
        if (collapseHeatThreshold < 0) {
            throw new IllegalArgumentException("collapse heat threshold must not be negative");
        }
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(worstShed, "worstShed");
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        Objects.requireNonNull(alarmCause, "alarmCause");
        if (state.region() != region) {
            throw new IllegalArgumentException(
                    "region " + region + " carries state for " + state.region());
        }
        if (nominalCapacityWattTicks < 0 || operationalEmitters < 0
                || demandWatts < 0 || deliveredWatts < 0) {
            throw new IllegalArgumentException("status quantities must not be negative");
        }
    }

    /**
     * The watts this region asked for and did not receive.
     *
     * @return non-negative unmet demand
     */
    public int unmetDemandWatts() {
        return Math.max(0, demandWatts - deliveredWatts);
    }
}
