package dev.voidcraft.contract.shield;

import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldAlarmCause;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;

/**
 * One region's shield power detail for a SHIELDS-permitted station observer.
 *
 * <p>Stocks ride as permille of their thresholds, matching Engineering's reactor rows; demand
 * and delivery ride as watts, because "how many watts is my shield short" is the number the
 * crew acts on. Emitter keys and cells never appear.
 *
 * @param region the face
 * @param chargePermille charge, of nominal capacity; over 1000 means overcharge is held
 * @param overchargePermille overcharge held, of nominal capacity
 * @param heatPermille heat, of the collapse threshold, capped at 2000
 * @param stressPermille overcharge stress, of the collapse-stress threshold, capped at 2000
 * @param overchargeTargetPermille the commanded ceiling
 * @param operationalEmitters how many of the region's emitters were operational
 * @param demandWatts the watts the region asked for this tick
 * @param deliveredWatts the watts served
 * @param worstShed why the region was underserved, {@code NONE} when it was not
 * @param enabled the crew switch
 * @param collapsed whether the region has failed
 * @param tripped whether protection is holding the region down
 * @param alarmLevel the severity of the state
 * @param alarmCause the dominant condition behind the alarm
 */
public record ShieldQuadrantPowerProjection(
        ShieldRegion region,
        int chargePermille,
        int overchargePermille,
        int heatPermille,
        int stressPermille,
        int overchargeTargetPermille,
        int operationalEmitters,
        int demandWatts,
        int deliveredWatts,
        PowerShedReason worstShed,
        boolean enabled,
        boolean collapsed,
        boolean tripped,
        ThermalAlarmLevel alarmLevel,
        ShieldAlarmCause alarmCause) {

    public ShieldQuadrantPowerProjection {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(worstShed, "worstShed");
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        Objects.requireNonNull(alarmCause, "alarmCause");
        if (chargePermille < 0 || overchargePermille < 0 || heatPermille < 0
                || stressPermille < 0 || overchargeTargetPermille < 0
                || operationalEmitters < 0 || demandWatts < 0 || deliveredWatts < 0) {
            throw new IllegalArgumentException("projection values must not be negative");
        }
    }
}
