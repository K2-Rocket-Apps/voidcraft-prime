package dev.voidcraft.model.shield;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * One shield region's advance by one tick: the successor state plus every derived flow a caller
 * or a conservation test needs.
 *
 * <p>Two identities are checkable against the prior state, both in exact integers:
 *
 * <pre>
 * floor(before.charge) + before.overcharge + delivered
 *     == floor(next.charge) + next.overcharge + vented
 * before.heat + heatIn == next.heat + heatRemoved
 * </pre>
 *
 * <p>{@code vented} is energy that left the simulation — capacity clamps, unsupported decay, and
 * protective venting on a trip or collapse — and is never silently discarded from the ledger.
 *
 * @param next the successor state
 * @param demandWatts the recharge and overcharge watts this region asked for this tick
 * @param deliveredWatts the watts the allocator actually served this tick
 * @param rechargeStored delivered watt-ticks stored below nominal capacity
 * @param overchargeStored delivered watt-ticks stored above nominal capacity
 * @param vented watt-ticks that left the region: clamps, decay, and protective venting
 * @param heatIn heat generated this tick: recharge and overcharge-hold terms
 * @param heatRemoved heat passive and emitter cooling removed this tick
 * @param trippedThisTick whether protection tripped the region this tick
 * @param collapsedThisTick whether the region collapsed this tick
 * @param collapsedByStress whether a collapse this tick was driven by overcharge stress rather
 *     than heat, which decides relay and console damage intents
 * @param recoveredThisTick whether a collapsed region recovered this tick
 * @param damagingTick whether heat is at or above the collapse threshold, so emitters take damage
 * @param nominalCapacityWattTicks the emitter-derived nominal capacity used this tick
 * @param operationalEmitters how many of the region's emitters were operational this tick
 * @param alarmLevel the severity of the successor state
 * @param alarmCause the dominant condition behind the alarm
 */
public record ShieldQuadrantTick(
        ShieldRegionState next,
        int demandWatts,
        int deliveredWatts,
        int rechargeStored,
        int overchargeStored,
        int vented,
        int heatIn,
        int heatRemoved,
        boolean trippedThisTick,
        boolean collapsedThisTick,
        boolean collapsedByStress,
        boolean recoveredThisTick,
        boolean damagingTick,
        int nominalCapacityWattTicks,
        int operationalEmitters,
        ThermalAlarmLevel alarmLevel,
        ShieldAlarmCause alarmCause) {

    public ShieldQuadrantTick {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        Objects.requireNonNull(alarmCause, "alarmCause");
        if (demandWatts < 0 || deliveredWatts < 0 || rechargeStored < 0
                || overchargeStored < 0 || vented < 0 || heatIn < 0 || heatRemoved < 0) {
            throw new IllegalArgumentException("tick flows must not be negative");
        }
        if (nominalCapacityWattTicks < 0 || operationalEmitters < 0) {
            throw new IllegalArgumentException(
                    "capacity and emitter counts must not be negative");
        }
        if (rechargeStored + overchargeStored > deliveredWatts) {
            throw new IllegalArgumentException("a region cannot store more than was delivered");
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

    /**
     * Whether the energy identity holds against the state this tick advanced.
     *
     * @param before the state passed to {@link ShieldPowerMath#tick}
     * @return true when both sides are equal
     */
    public boolean conservesEnergy(ShieldRegionState before) {
        Objects.requireNonNull(before, "before");
        long left = Math.addExact(
                Math.addExact((long) Math.floor(before.charge()), before.overcharge()),
                deliveredWatts);
        long right = Math.addExact(
                Math.addExact((long) Math.floor(next.charge()), next.overcharge()),
                vented);
        return left == right;
    }

    /**
     * Whether the heat identity holds against the state this tick advanced.
     *
     * @param before the state passed to {@link ShieldPowerMath#tick}
     * @return true when both sides are equal
     */
    public boolean conservesHeat(ShieldRegionState before) {
        Objects.requireNonNull(before, "before");
        return Math.addExact(before.heat(), heatIn)
                == Math.addExact(next.heat(), heatRemoved);
    }
}
