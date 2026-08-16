package dev.voidcraft.model.shield;

/**
 * Complete Issue #21 balance configuration for the per-quadrant shield power simulation.
 *
 * <p>Every threshold the quadrant step enforces is a field here, never a constant inside
 * {@link ShieldPowerMath}: an operator rebalances a server without a code change, and a test can
 * prove which limit did the work. Nothing in this record is an architectural contract; the maximum
 * overcharge in particular is data, as the issue's non-goals require. Units are watts per tick for
 * rates, watt-ticks for stocks, and abstract heat units matching ADR-0017's reactor stocks.
 *
 * @param perEmitterCapacityWattTicks nominal capacity each operational emitter adds to its region
 * @param perEmitterRechargeWatts most recharge watts one operational emitter can draw per tick
 * @param maxOverchargePermille hardest overcharge ceiling a command may ask for, of nominal
 *     capacity, at least 1000 (1000 = no overcharge)
 * @param rechargeHeatPerHundredWattTicks heat produced per hundred watt-ticks stored, floored
 * @param overchargeHoldHeatPermille heat produced per tick per thousand overcharge watt-ticks held
 * @param passiveHeatRemovalPerTick heat every region sheds per tick regardless of emitters
 * @param emitterCoolingPerTick additional heat removal each operational emitter contributes
 * @param warningHeat heat at or above which the region alarms
 * @param tripHeat heat at or above which a protected region trips
 * @param collapseHeat heat at or above which the region collapses and emitters take damage
 * @param autoTripEnabled whether protection trips the region at {@link #tripHeat()} and at
 *     {@link #overchargeTripStress()}; disabling it is how a crew reaches collapse
 * @param overchargeStressGainPermille stress gained per tick per thousand permille of overcharge
 *     above nominal
 * @param hotOverchargeStressBonus extra stress per tick while overcharged at or above
 *     {@link #warningHeat()}
 * @param stressDecayPerTick stress removed per tick while no overcharge is held
 * @param overchargeTripStress stress at which a protected region trips
 * @param overchargeCollapseStress stress at which the region collapses
 * @param tripCooldownTicks ticks a tripped region refuses recharge and overcharge
 * @param collapseRecoveryTicks ticks a collapsed region needs before it can recover
 * @param unsupportedDecayPerTick charge lost per tick while a region has no operational emitter
 * @param emitterDamagePerDamagingTick health each queued emitter damage intent removes
 * @param relayDamageOnCollapse health the adjacent conducting relay node loses on an
 *     overcharge-driven collapse, zero to disable
 * @param consoleDamageOnCollapse health a component at the commanding station's cell loses on an
 *     overcharge-driven collapse, zero to disable
 * @param damageIntentBudgetPerTick most damage intents one ship commits in one tick
 */
public record ShieldTuning(
        int perEmitterCapacityWattTicks,
        int perEmitterRechargeWatts,
        int maxOverchargePermille,
        int rechargeHeatPerHundredWattTicks,
        int overchargeHoldHeatPermille,
        int passiveHeatRemovalPerTick,
        int emitterCoolingPerTick,
        int warningHeat,
        int tripHeat,
        int collapseHeat,
        boolean autoTripEnabled,
        int overchargeStressGainPermille,
        int hotOverchargeStressBonus,
        int stressDecayPerTick,
        int overchargeTripStress,
        int overchargeCollapseStress,
        int tripCooldownTicks,
        int collapseRecoveryTicks,
        int unsupportedDecayPerTick,
        int emitterDamagePerDamagingTick,
        int relayDamageOnCollapse,
        int consoleDamageOnCollapse,
        int damageIntentBudgetPerTick) {

    /**
     * Range bounds in the ADR-0020 D3 style: each keeps the integer tick arithmetic exact for
     * any legal combination (4096 emitters at the capacity bound still fits an {@code int}
     * with the maximum overcharge applied), and each sits far above any real balance value. A
     * tuning outside them is refused at construction rather than truncating silently at run
     * time.
     */
    public static final int MAX_PER_EMITTER_CAPACITY = 262_144;

    /** Largest per-emitter recharge rate, watts per tick. */
    public static final int MAX_PER_EMITTER_RECHARGE = 65_536;

    /** Largest commanded overcharge ceiling the architecture can account exactly. */
    public static final int MAX_OVERCHARGE_PERMILLE_BOUND = 2_000;

    public ShieldTuning {
        if (perEmitterCapacityWattTicks <= 0
                || perEmitterCapacityWattTicks > MAX_PER_EMITTER_CAPACITY
                || perEmitterRechargeWatts <= 0
                || perEmitterRechargeWatts > MAX_PER_EMITTER_RECHARGE) {
            throw new IllegalArgumentException(
                    "per-emitter capacity and recharge must be positive and inside the "
                            + "exactness bounds");
        }
        if (maxOverchargePermille < 1000
                || maxOverchargePermille > MAX_OVERCHARGE_PERMILLE_BOUND) {
            throw new IllegalArgumentException(
                    "max overcharge permille must be in [1000, "
                            + MAX_OVERCHARGE_PERMILLE_BOUND + "], got " + maxOverchargePermille);
        }
        if (rechargeHeatPerHundredWattTicks < 0 || rechargeHeatPerHundredWattTicks > 100
                || overchargeHoldHeatPermille < 0 || overchargeHoldHeatPermille > 1000) {
            throw new IllegalArgumentException(
                    "heat production rates must not be negative or above their exactness bounds");
        }
        if (passiveHeatRemovalPerTick < 0 || emitterCoolingPerTick < 0) {
            throw new IllegalArgumentException("heat removal rates must not be negative");
        }
        if (warningHeat <= 0 || warningHeat >= tripHeat || tripHeat >= collapseHeat) {
            throw new IllegalArgumentException(
                    "heat thresholds must satisfy 0 < warning < trip < collapse");
        }
        if (overchargeStressGainPermille < 0 || hotOverchargeStressBonus < 0) {
            throw new IllegalArgumentException("stress gains must not be negative");
        }
        if (stressDecayPerTick <= 0) {
            throw new IllegalArgumentException(
                    "stress decay must be positive, got " + stressDecayPerTick);
        }
        if (overchargeTripStress <= 0 || overchargeTripStress >= overchargeCollapseStress) {
            throw new IllegalArgumentException(
                    "stress thresholds must satisfy 0 < trip < collapse");
        }
        if (tripCooldownTicks <= 0 || collapseRecoveryTicks <= 0) {
            throw new IllegalArgumentException("trip and recovery countdowns must be positive");
        }
        if (unsupportedDecayPerTick < 0) {
            throw new IllegalArgumentException(
                    "unsupported decay must not be negative, got " + unsupportedDecayPerTick);
        }
        if (emitterDamagePerDamagingTick <= 0) {
            throw new IllegalArgumentException(
                    "emitter damage must be positive, got " + emitterDamagePerDamagingTick);
        }
        if (relayDamageOnCollapse < 0 || consoleDamageOnCollapse < 0) {
            throw new IllegalArgumentException("collapse damage amounts must not be negative");
        }
        if (damageIntentBudgetPerTick <= 0) {
            throw new IllegalArgumentException(
                    "damage intent budget must be positive, got " + damageIntentBudgetPerTick);
        }
    }

    /** The shipped default balance. Tests build stricter tunings to reach thresholds quickly. */
    public static ShieldTuning defaults() {
        return new ShieldTuning(
                96, 8, 1500, 25, 30, 2, 1, 60, 120, 200, true,
                40, 10, 25, 2_000, 4_000, 100, 200, 4, 2, 10, 6, 8);
    }
}
