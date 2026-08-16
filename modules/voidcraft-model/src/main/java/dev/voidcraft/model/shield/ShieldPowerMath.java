package dev.voidcraft.model.shield;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * Pure Issue #21 shield quadrant math: demand, allocation of delivered watts to charge and
 * overcharge, heat, deterministic overcharge stress, trips, collapse, and recovery.
 *
 * <p>Every quantity is an exact integer and both tick identities are checkable on the returned
 * {@link ShieldQuadrantTick}. Thresholds come from {@link ShieldTuning}; nothing here hard-codes
 * a balance number. There is no randomness: failure risk is an integer stress stock that follows
 * real delivered power, heat, duration, and emitter state, so every failure is explainable after
 * the fact.
 */
public final class ShieldPowerMath {

    private ShieldPowerMath() {
    }

    /**
     * The nominal capacity a region's operational emitters support.
     *
     * @param tuning the balance configuration
     * @param operationalEmitters how many of the region's emitters are operational
     * @return non-negative watt-ticks, zero without emitters
     */
    public static int nominalCapacity(ShieldTuning tuning, int operationalEmitters) {
        Objects.requireNonNull(tuning, "tuning");
        requireEmitterCount(operationalEmitters);
        return Math.multiplyExact(tuning.perEmitterCapacityWattTicks(), operationalEmitters);
    }

    /**
     * The overcharge a region may hold above nominal capacity under its commanded target,
     * bounded by the configured maximum.
     *
     * @param tuning the balance configuration
     * @param nominalCapacity the emitter-derived nominal capacity
     * @param targetPermille the commanded ceiling, at least 1000
     * @return non-negative watt-ticks
     */
    public static int allowedOvercharge(
            ShieldTuning tuning, int nominalCapacity, int targetPermille) {
        Objects.requireNonNull(tuning, "tuning");
        if (nominalCapacity < 0) {
            throw new IllegalArgumentException(
                    "nominal capacity must not be negative, got " + nominalCapacity);
        }
        if (targetPermille < 1000) {
            throw new IllegalArgumentException(
                    "target permille must be at least 1000, got " + targetPermille);
        }
        int effective = Math.min(targetPermille, tuning.maxOverchargePermille());
        return Math.toIntExact((long) nominalCapacity * (effective - 1000) / 1000);
    }

    /**
     * The recharge and overcharge watts a region should ask the allocator for this tick.
     *
     * <p>A disabled, collapsed, tripped, or emitterless region asks for nothing: energy is never
     * granted without a powered, reachable emitter path, and a tripped region refuses power for
     * its whole cooldown.
     *
     * @param state the region state after the last commit
     * @param tuning the balance configuration
     * @param operationalEmitters how many of the region's emitters are operational
     * @return non-negative watts, bounded by the emitters' combined recharge rate
     */
    public static int demand(ShieldRegionState state, ShieldTuning tuning, int operationalEmitters) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        requireEmitterCount(operationalEmitters);
        if (!state.enabled() || state.collapsed() || state.tripTicksRemaining() > 0
                || operationalEmitters == 0) {
            return 0;
        }
        int nominal = nominalCapacity(tuning, operationalEmitters);
        int allowedOver = allowedOvercharge(tuning, nominal, state.overchargeTargetPermille());
        int charge = Math.min((int) Math.floor(state.charge()), nominal);
        int over = Math.min(state.overcharge(), allowedOver);
        int need = Math.addExact(nominal - charge, allowedOver - over);
        int rate = Math.multiplyExact(tuning.perEmitterRechargeWatts(), operationalEmitters);
        return Math.min(need, rate);
    }

    /**
     * Advances one region by one tick.
     *
     * @param state the region state after the last commit
     * @param tuning the balance configuration
     * @param operationalEmitters how many of the region's emitters are operational
     * @param deliveredWatts the watts the allocator served this region's emitters this tick
     * @param demandWatts the watts declared for this region this tick, for unmet-demand reporting
     * @return the successor state and every derived flow
     */
    public static ShieldQuadrantTick tick(
            ShieldRegionState state,
            ShieldTuning tuning,
            int operationalEmitters,
            int deliveredWatts,
            int demandWatts) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        requireEmitterCount(operationalEmitters);
        if (deliveredWatts < 0 || demandWatts < 0) {
            throw new IllegalArgumentException("delivered and demanded watts must not be negative");
        }
        int nominal = nominalCapacity(tuning, operationalEmitters);
        int allowedOver = allowedOvercharge(tuning, nominal, state.overchargeTargetPermille());

        int vented = 0;
        int trip = Math.max(0, state.tripTicksRemaining() - 1);
        int recovery = state.collapsed() ? Math.max(0, state.recoveryTicksRemaining() - 1) : 0;
        boolean collapsed = state.collapsed();

        int charge = (int) Math.floor(state.charge());
        int over = state.overcharge();
        double nextCapacity;
        if (operationalEmitters == 0) {
            // An unsupported field keeps its last-known capacity and leaks charge gradually; the
            // overcharge it can no longer sustain vents at once. Capacity is not clamped to the
            // zero nominal, or the whole charge would vent in one tick and the decay rate would
            // be dead data.
            nextCapacity = state.capacity();
            vented += over;
            over = 0;
            int decay = Math.min(charge, tuning.unsupportedDecayPerTick());
            charge -= decay;
            vented += decay;
        } else {
            // Capacity clamps: emitters lost since the last tick shed the charge they supported.
            nextCapacity = Math.max(1, nominal);
            int clampedCharge = Math.min(charge, nominal);
            vented += charge - clampedCharge;
            charge = clampedCharge;
            int clampedOver = Math.min(over, allowedOver);
            vented += over - clampedOver;
            over = clampedOver;
        }

        // Store delivered energy: base charge first, then overcharge up to the commanded target.
        int rechargeStored = 0;
        int overchargeStored = 0;
        int undeliverable = deliveredWatts;
        boolean accepting = state.enabled() && !collapsed && trip == 0 && operationalEmitters > 0;
        if (accepting) {
            rechargeStored = Math.min(undeliverable, nominal - charge);
            charge += rechargeStored;
            undeliverable -= rechargeStored;
            overchargeStored = Math.min(undeliverable, allowedOver - over);
            over += overchargeStored;
            undeliverable -= overchargeStored;
        }
        vented += undeliverable;

        // Heat: recharge work plus the cost of holding a field above its nominal capacity.
        int heatIn = Math.addExact(
                Math.toIntExact((long) rechargeStored
                        * tuning.rechargeHeatPerHundredWattTicks() / 100),
                Math.toIntExact((long) over * tuning.overchargeHoldHeatPermille() / 1000));
        int removal = Math.addExact(
                tuning.passiveHeatRemovalPerTick(),
                Math.multiplyExact(tuning.emitterCoolingPerTick(), operationalEmitters));
        int heatRemoved = Math.min(Math.addExact(state.heat(), heatIn), removal);
        int heat = state.heat() + heatIn - heatRemoved;

        // Deterministic overcharge risk: proportional to how far above nominal, worse when hot.
        int stress = state.overchargeStress();
        if (over > 0 && nominal > 0) {
            int overPermille = (int) ((long) over * 1000 / nominal);
            stress = Math.addExact(stress,
                    (int) ((long) overPermille * tuning.overchargeStressGainPermille() / 1000));
            if (heat >= tuning.warningHeat()) {
                stress = Math.addExact(stress, tuning.hotOverchargeStressBonus());
            }
        } else {
            stress = Math.max(0, stress - tuning.stressDecayPerTick());
        }

        // Collapse outranks a trip; a protected region trips instead and vents its overcharge.
        boolean collapsedThisTick = false;
        boolean collapsedByStress = false;
        boolean trippedThisTick = false;
        boolean recoveredThisTick = false;
        if (!collapsed
                && (heat >= tuning.collapseHeat() || stress >= tuning.overchargeCollapseStress())) {
            collapsed = true;
            collapsedThisTick = true;
            collapsedByStress = stress >= tuning.overchargeCollapseStress();
            recovery = tuning.collapseRecoveryTicks();
            vented += charge + over;
            charge = 0;
            over = 0;
            stress = 0;
        } else if (!collapsed && tuning.autoTripEnabled() && trip == 0
                && (heat >= tuning.tripHeat() || stress >= tuning.overchargeTripStress())) {
            trippedThisTick = true;
            trip = tuning.tripCooldownTicks();
            vented += over;
            over = 0;
            stress = 0;
        }

        if (collapsed && !collapsedThisTick && recovery == 0 && heat < tuning.warningHeat()) {
            collapsed = false;
            recoveredThisTick = true;
        }

        boolean damagingTick = heat >= tuning.collapseHeat();
        ThermalAlarmLevel level;
        ShieldAlarmCause cause;
        if (heat >= tuning.collapseHeat()) {
            level = ThermalAlarmLevel.DAMAGING;
            cause = ShieldAlarmCause.HEAT;
        } else if (collapsed) {
            level = ThermalAlarmLevel.CRITICAL;
            cause = collapsedByStress ? ShieldAlarmCause.OVERCHARGE_STRESS
                    : heat >= tuning.warningHeat() ? ShieldAlarmCause.HEAT
                    : ShieldAlarmCause.NONE;
        } else if (heat >= tuning.tripHeat()) {
            level = ThermalAlarmLevel.CRITICAL;
            cause = ShieldAlarmCause.HEAT;
        } else if (stress >= tuning.overchargeTripStress()) {
            level = ThermalAlarmLevel.CRITICAL;
            cause = ShieldAlarmCause.OVERCHARGE_STRESS;
        } else if (heat >= tuning.warningHeat()) {
            level = ThermalAlarmLevel.WARNING;
            cause = ShieldAlarmCause.HEAT;
        } else if (stress > 0) {
            level = ThermalAlarmLevel.WARNING;
            cause = ShieldAlarmCause.OVERCHARGE_STRESS;
        } else if (operationalEmitters == 0) {
            level = ThermalAlarmLevel.WARNING;
            cause = ShieldAlarmCause.NO_EMITTERS;
        } else {
            level = ThermalAlarmLevel.NOMINAL;
            cause = ShieldAlarmCause.NONE;
        }

        ShieldRegionState next = new ShieldRegionState(
                state.region(),
                nextCapacity,
                charge,
                state.enabled(),
                collapsed,
                state.frequency(),
                state.emitters(),
                heat,
                over,
                stress,
                trip,
                collapsed ? recovery : 0,
                state.overchargeTargetPermille(),
                state.targetFrequencyDeciGhz(),
                state.modulationPhaseTicks(),
                state.reinforcementPermille());
        return new ShieldQuadrantTick(
                next,
                demandWatts,
                deliveredWatts,
                rechargeStored,
                overchargeStored,
                vented,
                heatIn,
                heatRemoved,
                trippedThisTick,
                collapsedThisTick,
                collapsedByStress,
                recoveredThisTick,
                damagingTick,
                nominal,
                operationalEmitters,
                level,
                cause);
    }

    private static void requireEmitterCount(int operationalEmitters) {
        if (operationalEmitters < 0) {
            throw new IllegalArgumentException(
                    "operational emitter count must not be negative, got " + operationalEmitters);
        }
    }
}
