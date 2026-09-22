package dev.voidcraft.model.weapon;

import java.util.Objects;

/**
 * Fixed per-{@link WeaponKind} balance constants. Not persisted — every mount of a kind shares
 * one tuning, looked up by kind at the call site, exactly like
 * {@link dev.voidcraft.model.shield.ShieldTuning}.
 *
 * @param kind which family this tuning is for
 * @param capacitorCapacity maximum stored shot energy
 * @param chargeRateWattsPerTick watts requested per tick while the capacitor is not full
 * @param shotEnergyCost capacitor energy consumed per shot
 * @param cooldownTicks ticks before another shot may be requested
 * @param heatPerShot heat added per shot
 * @param passiveCoolingPerTick heat removed per tick regardless of firing
 * @param warningHeat heat at or above which the alarm level becomes WARNING
 * @param trippingHeat heat at or above which the alarm level becomes CRITICAL and firing is refused
 * @param damagingHeat heat at or above which the alarm level becomes DAMAGING and the weapon takes damage
 * @param maxRangeCells the longest a shot may travel, in ship-local cells
 * @param arcToleranceMilliDegrees maximum angle between the mount's forward axis and a requested
 *     aim direction, in thousandths of a degree; zero means the aim must equal the forward axis
 * @param damageIntentBudgetPerTick maximum overheat self-damage intents this weapon may queue per tick
 */
public record WeaponTuning(
        WeaponKind kind,
        int capacitorCapacity,
        int chargeRateWattsPerTick,
        int shotEnergyCost,
        int cooldownTicks,
        int heatPerShot,
        int passiveCoolingPerTick,
        int warningHeat,
        int trippingHeat,
        int damagingHeat,
        int maxRangeCells,
        int arcToleranceMilliDegrees,
        int damageIntentBudgetPerTick) {

    public WeaponTuning {
        Objects.requireNonNull(kind, "kind");
        requirePositive(capacitorCapacity, "capacitorCapacity");
        requirePositive(chargeRateWattsPerTick, "chargeRateWattsPerTick");
        requirePositive(shotEnergyCost, "shotEnergyCost");
        if (shotEnergyCost > capacitorCapacity) {
            throw new IllegalArgumentException("shotEnergyCost must not exceed capacitorCapacity");
        }
        requireNonNegative(cooldownTicks, "cooldownTicks");
        requirePositive(heatPerShot, "heatPerShot");
        requireNonNegative(passiveCoolingPerTick, "passiveCoolingPerTick");
        if (!(0 < warningHeat && warningHeat < trippingHeat && trippingHeat < damagingHeat)) {
            throw new IllegalArgumentException(
                    "heat thresholds must satisfy 0 < warning < tripping < damaging");
        }
        requirePositive(maxRangeCells, "maxRangeCells");
        requireNonNegative(arcToleranceMilliDegrees, "arcToleranceMilliDegrees");
        requirePositive(damageIntentBudgetPerTick, "damageIntentBudgetPerTick");
    }

    /**
     * A turreted beam weapon: fast cycle, a narrow but nonzero aim tolerance. Heat per shot
     * (40) outpaces passive cooling over one cooldown (20 ticks at 1/tick = 20), so firing at
     * the maximum legal cadence accumulates heat cycle over cycle: it reaches WARNING within a
     * few shots and self-limits at CRITICAL, rather than always fully cooling between shots.
     */
    public static WeaponTuning beamDefaults() {
        return new WeaponTuning(WeaponKind.BEAM, 1000, 200, 250, 20, 40, 1, 50, 80, 110, 128, 5000, 4);
    }

    /**
     * A fixed spinal weapon: slow cycle, heavy shot, zero aim tolerance. Heat per shot (250)
     * outpaces passive cooling over one cooldown (100 ticks at 2/tick = 200), so sustained
     * maximum-cadence fire eventually reaches DAMAGING and takes real self-damage, not just
     * CRITICAL self-throttling.
     */
    public static WeaponTuning spinalDefaults() {
        return new WeaponTuning(WeaponKind.SPINAL, 4000, 400, 4000, 100, 250, 2, 300, 500, 700, 256, 0, 4);
    }

    /**
     * The one tuning every mount of a kind shares.
     *
     * <p>The single place a kind becomes its tuning, so {@code WeaponSystem} and anything that
     * reports a mount's readiness read the same numbers rather than each keeping its own switch.
     *
     * @param kind the mount's family
     * @return that family's tuning
     */
    public static WeaponTuning forKind(WeaponKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case BEAM -> beamDefaults();
            case SPINAL -> spinalDefaults();
        };
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }

    private static void requireNonNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative, got " + value);
        }
    }
}
