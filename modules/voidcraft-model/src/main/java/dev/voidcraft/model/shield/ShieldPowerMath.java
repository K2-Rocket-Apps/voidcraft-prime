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
 *
 * <p>Issue #271 replaced the operational-emitter count with a {@link ShieldEmitterSupport}: capacity,
 * recharge rate and emitter cooling scale by the region's summed class weight over 1000 rather
 * than by a count. For a region of standard emitters the sum is exactly {@code 1000·n}, so every
 * integer this class computes is the one the count produced; the {@code int}-count overloads remain
 * and mean exactly that. The arithmetic runs in {@code long} and narrows with
 * {@link Math#toIntExact}, so it is exact up to {@link ShieldEmitterSupport#EXACT_WEIGHT_PERMILLE_BOUND}
 * and refuses rather than wraps beyond it, as {@code Math.multiplyExact} did before.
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
        requireEmitterCount(operationalEmitters);
        return nominalCapacity(tuning, ShieldEmitterSupport.standard(operationalEmitters));
    }

    /**
     * The nominal capacity a region's operational emitters support, by class weight.
     *
     * @param tuning the balance configuration
     * @param support the region's operational emitters
     * @return non-negative watt-ticks, zero without emitters
     */
    public static int nominalCapacity(ShieldTuning tuning, ShieldEmitterSupport support) {
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(support, "support");
        return support.scaled(tuning.perEmitterCapacityWattTicks());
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
        requireEmitterCount(operationalEmitters);
        return demand(state, tuning, ShieldEmitterSupport.standard(operationalEmitters));
    }

    /**
     * The recharge and overcharge watts a region should ask for this tick, by class weight. A
     * region whose emitters cannot overcharge asks for none.
     *
     * @param state the region state after the last commit
     * @param tuning the balance configuration
     * @param support the region's operational emitters
     * @return non-negative watts, bounded by the emitters' combined recharge rate
     */
    public static int demand(ShieldRegionState state, ShieldTuning tuning, ShieldEmitterSupport support) {
        return demand(state, tuning, support, 1.0);
    }

    /**
     * The recharge and overcharge watts a region should ask for this tick, with its emitters' recharge rate scaled
     * by the Helm's shield factor (task #35, ADR-0098). Delivered watts are what a region stores, so a faster rate
     * served is a faster recharge, and a slower one a slower.
     *
     * @param state the region state after the last commit
     * @param tuning the balance configuration
     * @param support the region's operational emitters
     * @param rateFactor the shields' factor, {@code 0.5} to {@code 2.0}; exactly 1 when balanced
     * @return non-negative watts, bounded by the scaled recharge rate
     */
    public static int demand(ShieldRegionState state, ShieldTuning tuning, ShieldEmitterSupport support,
            double rateFactor) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(support, "support");
        if (!(rateFactor > 0.0) || !Double.isFinite(rateFactor)) {
            throw new IllegalArgumentException("a recharge factor must be positive, got " + rateFactor);
        }
        if (!state.enabled() || state.collapsed() || state.tripTicksRemaining() > 0
                || support.operationalEmitters() == 0) {
            return 0;
        }
        int nominal = nominalCapacity(tuning, support);
        int allowedOver = allowedOvercharge(tuning, nominal, state.overchargeTargetPermille(), support);
        int charge = Math.min((int) Math.floor(state.charge()), nominal);
        int over = Math.min(state.overcharge(), allowedOver);
        int need = Math.addExact(nominal - charge, allowedOver - over);
        int rate = rateFactor == 1.0 ? support.rechargeScaled(tuning.perEmitterRechargeWatts())
                : (int) Math.round(support.rechargeScaled(tuning.perEmitterRechargeWatts()) * rateFactor);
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
        requireEmitterCount(operationalEmitters);
        return tick(state, tuning, ShieldEmitterSupport.standard(operationalEmitters), deliveredWatts, demandWatts);
    }

    /**
     * Advances one region by one tick, by class weight.
     *
     * @param state the region state after the last commit
     * @param tuning the balance configuration
     * @param support the region's operational emitters
     * @param deliveredWatts the watts the allocator served this region's emitters this tick
     * @param demandWatts the watts declared for this region this tick, for unmet-demand reporting
     * @return the successor state and every derived flow
     */
    public static ShieldQuadrantTick tick(
            ShieldRegionState state,
            ShieldTuning tuning,
            ShieldEmitterSupport support,
            int deliveredWatts,
            int demandWatts) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(support, "support");
        int operationalEmitters = support.operationalEmitters();
        if (deliveredWatts < 0 || demandWatts < 0) {
            throw new IllegalArgumentException("delivered and demanded watts must not be negative");
        }
        int nominal = nominalCapacity(tuning, support);
        int allowedOver = allowedOvercharge(tuning, nominal, state.overchargeTargetPermille(), support);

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

        // ADR-0174: thresholds grow with the thermal weight only supercapital and strategic emitters carry.
        int warningHeat = support.thermalScaled(tuning.warningHeat());
        int tripHeat = support.thermalScaled(tuning.tripHeat());
        int collapseHeat = support.thermalScaled(tuning.collapseHeat());

        // Heat: recharge work plus the cost of holding a field above its nominal capacity.
        int heatIn = Math.addExact(
                Math.toIntExact((long) rechargeStored
                        * tuning.rechargeHeatPerHundredWattTicks() / 100),
                Math.toIntExact((long) over * tuning.overchargeHoldHeatPermille() / 1000));
        int removal = Math.addExact(
                tuning.passiveHeatRemovalPerTick(),
                support.rechargeScaled(tuning.emitterCoolingPerTick()));
        int heatRemoved = Math.min(Math.addExact(state.heat(), heatIn), removal);
        int heat = state.heat() + heatIn - heatRemoved;

        // Deterministic overcharge risk: proportional to how far above nominal, worse when hot.
        int stress = state.overchargeStress();
        if (over > 0 && nominal > 0) {
            int overPermille = (int) ((long) over * 1000 / nominal);
            stress = Math.addExact(stress,
                    (int) ((long) overPermille * tuning.overchargeStressGainPermille() / 1000));
            if (heat >= warningHeat) {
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
                && (heat >= collapseHeat || stress >= tuning.overchargeCollapseStress())) {
            collapsed = true;
            collapsedThisTick = true;
            collapsedByStress = stress >= tuning.overchargeCollapseStress();
            recovery = support.recoveryScaled(tuning.collapseRecoveryTicks());
            vented += charge + over;
            charge = 0;
            over = 0;
            stress = 0;
        } else if (!collapsed && tuning.autoTripEnabled() && trip == 0
                && (heat >= tripHeat || stress >= tuning.overchargeTripStress())) {
            trippedThisTick = true;
            trip = support.recoveryScaled(tuning.tripCooldownTicks());
            vented += over;
            over = 0;
            stress = 0;
        }

        if (collapsed && !collapsedThisTick && recovery == 0 && heat < warningHeat) {
            collapsed = false;
            recoveredThisTick = true;
        }

        boolean damagingTick = heat >= collapseHeat;
        ThermalAlarmLevel level;
        ShieldAlarmCause cause;
        if (heat >= collapseHeat) {
            level = ThermalAlarmLevel.DAMAGING;
            cause = ShieldAlarmCause.HEAT;
        } else if (collapsed) {
            level = ThermalAlarmLevel.CRITICAL;
            cause = collapsedByStress ? ShieldAlarmCause.OVERCHARGE_STRESS
                    : heat >= warningHeat ? ShieldAlarmCause.HEAT
                    : ShieldAlarmCause.NONE;
        } else if (heat >= tripHeat) {
            level = ThermalAlarmLevel.CRITICAL;
            cause = ShieldAlarmCause.HEAT;
        } else if (stress >= tuning.overchargeTripStress()) {
            level = ThermalAlarmLevel.CRITICAL;
            cause = ShieldAlarmCause.OVERCHARGE_STRESS;
        } else if (heat >= warningHeat) {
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

    /**
     * The overcharge a region may hold, which is none when its emitters cannot hold one.
     */
    private static int allowedOvercharge(
            ShieldTuning tuning, int nominalCapacity, int targetPermille, ShieldEmitterSupport support) {
        int allowed = allowedOvercharge(tuning, nominalCapacity, targetPermille);
        return support.overchargeCapable() ? allowed : 0;
    }

    private static void requireEmitterCount(int operationalEmitters) {
        if (operationalEmitters < 0) {
            throw new IllegalArgumentException(
                    "operational emitter count must not be negative, got " + operationalEmitters);
        }
    }
}
