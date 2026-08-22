package dev.voidcraft.model.pointdefense;

/**
 * Fixed balance constants shared by every point-defense mount. Not persisted, exactly like
 * {@link dev.voidcraft.model.weapon.WeaponTuning}.
 *
 * @param engagementRangeMetres the longest distance to a threat this mount may engage
 * @param arcToleranceMilliDegrees maximum angle between the mount's forward axis and a threat's
 *     direction, in thousandths of a degree; zero means the threat must be dead ahead
 * @param cooldownTicks ticks before another engagement may be requested
 * @param heatPerEngagement heat added per engagement
 * @param passiveCoolingPerTick heat removed per tick regardless of engaging
 * @param warningHeat heat at or above which the alarm level becomes WARNING
 * @param trippingHeat heat at or above which the alarm level becomes CRITICAL and engaging is refused
 * @param damagingHeat heat at or above which the alarm level becomes DAMAGING and the mount takes damage
 * @param engagementPowerWatts watts drawn per engagement
 * @param baseInterceptChancePermille chance of a hit at full lock quality, in parts per thousand
 */
public record PointDefenseTuning(
        int engagementRangeMetres,
        int arcToleranceMilliDegrees,
        int cooldownTicks,
        int heatPerEngagement,
        int passiveCoolingPerTick,
        int warningHeat,
        int trippingHeat,
        int damagingHeat,
        int engagementPowerWatts,
        int baseInterceptChancePermille) {

    public PointDefenseTuning {
        requirePositive(engagementRangeMetres, "engagementRangeMetres");
        requireNonNegative(arcToleranceMilliDegrees, "arcToleranceMilliDegrees");
        requireNonNegative(cooldownTicks, "cooldownTicks");
        requirePositive(heatPerEngagement, "heatPerEngagement");
        requireNonNegative(passiveCoolingPerTick, "passiveCoolingPerTick");
        if (!(0 < warningHeat && warningHeat < trippingHeat && trippingHeat < damagingHeat)) {
            throw new IllegalArgumentException(
                    "heat thresholds must satisfy 0 < warning < tripping < damaging");
        }
        requirePositive(engagementPowerWatts, "engagementPowerWatts");
        if (baseInterceptChancePermille < 0 || baseInterceptChancePermille > 1000) {
            throw new IllegalArgumentException(
                    "baseInterceptChancePermille must be 0..1000, got " + baseInterceptChancePermille);
        }
    }

    /** A reasonable default point-defense mount tuning. */
    public static PointDefenseTuning defaults() {
        return new PointDefenseTuning(64, 15000, 10, 30, 2, 100, 200, 300, 400, 600);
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
