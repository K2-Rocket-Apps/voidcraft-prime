package dev.voidcraft.model.pointdefense;

/**
 * Fixed balance constants shared by every point-defense mount. Not persisted, exactly like
 * {@link dev.voidcraft.model.weapon.WeaponTuning}.
 *
 * @param engagementRangeMetres the longest distance to a threat this mount may engage
 * @param fieldOfFireMilliDegrees the half-angle of the fixed cone this mount can shoot into,
 *     measured from its forward axis, in thousandths of a degree; a threat whose bearing falls
 *     outside it cannot be engaged at any range.
 *     <p><b>Deliberately not called {@code arcToleranceMilliDegrees}</b>, the name
 *     {@link dev.voidcraft.model.launcher.LauncherTuning} and
 *     {@link dev.voidcraft.model.weapon.WeaponTuning} use for their own arc fields. Those are an
 *     <em>aim tolerance</em>: a player commands a fire direction and the mount refuses
 *     {@code OUT_OF_ARC} if the commanded direction differs from the mount's forward axis by more
 *     than the tolerance. A point-defense mount is never aimed by anyone and never turns
 *     ({@code ComponentPlacement.forwardInWorld} is static), so this value is not a tolerance
 *     around a request — it is the whole cone of sky the mount covers, and a value that reads
 *     reasonable as an aim tolerance is close to blind as a field of fire
 * @param cooldownTicks ticks before another engagement may be requested
 * @param heatPerEngagement heat added per engagement
 * @param passiveCoolingPerTick heat removed per tick regardless of engaging
 * @param warningHeat heat at or above which the alarm level becomes WARNING
 * @param trippingHeat heat at or above which the alarm level becomes CRITICAL and engaging is refused
 * @param damagingHeat heat at or above which the alarm level becomes DAMAGING. It is a thermal-alarm
 *     signal only: {@code PointDefenseSystem.solve} applies no self-damage, and this record carries
 *     no {@code damageIntentBudgetPerTick}-equivalent to budget any with — see that method's own
 *     javadoc
 * @param engagementPowerWatts watts drawn per engagement
 * @param baseInterceptChancePermille chance of a hit at full lock quality, in parts per thousand
 */
public record PointDefenseTuning(
        int engagementRangeMetres,
        int fieldOfFireMilliDegrees,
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
        requireNonNegative(fieldOfFireMilliDegrees, "fieldOfFireMilliDegrees");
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

    /**
     * A reasonable default point-defense mount tuning.
     *
     * <p>The field of fire is 75 degrees — a 150-degree cone, roughly the forward hemisphere minus
     * its rim. It was 15 degrees until a whole-branch review pointed out what that actually means
     * for a mount that cannot turn: a 15-degree half-angle cone subtends about 1.7% of the sphere,
     * so a mount could engage almost nothing that was not already flying straight down its own
     * barrel, and every test written against it happened to place its threat on exactly that axis.
     * 75 degrees makes a mount cover the side of the hull it is bolted to, which is what a
     * hull-mounted close-in weapon is for, and still leaves everything behind it to the mounts
     * facing that way.
     */
    public static PointDefenseTuning defaults() {
        return new PointDefenseTuning(64, 75000, 10, 30, 2, 100, 200, 300, 400, 600);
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
