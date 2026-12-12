package dev.voidcraft.model.pointdefense;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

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

    /**
     * A light point-defense mount (Issue #271): a 60-degree field of fire and six tenths of the
     * standard rate of fire, which is a 17-tick cycle rather than 10. At that cycle two per tick of
     * cooling sheds more than one engagement's 30 heat, so a light mount never climbs to WARNING.
     *
     * @return the light tuning
     */
    public static PointDefenseTuning light() {
        return new PointDefenseTuning(64, 60000, 17, 30, 2, 100, 200, 300, 400, 600);
    }

    /**
     * A capital point-defense mount (Issue #271): a 90-degree field of fire and 1.8 times the
     * standard rate of fire, a 6-tick cycle (10 / 1.8 = 5.6, rounded to the nearest whole tick,
     * which is 1.67 times the rate). Its cooling doubles to 4 per tick so that sustained fire
     * heats it at the standard mount's one net heat per tick rather than nearly twice that — a
     * faster gun on the same barrel would otherwise overheat itself out of the fight sooner than
     * the standard one it is meant to outclass.
     *
     * @return the capital tuning
     */
    public static PointDefenseTuning capital() {
        return new PointDefenseTuning(64, 90000, 6, 30, 4, 100, 200, 300, 400, 600);
    }

    /**
     * A supercapital mount (ADR-0174): reaches 96 m over a 110-degree half-field and engages every 5 ticks,
     * cooled at 6 a tick, at 1,200 W an engagement.
     *
     * @return the supercapital tuning
     */
    public static PointDefenseTuning supercapital() {
        return new PointDefenseTuning(96, 110000, 5, 30, 6, 120, 240, 360, 1200, 650);
    }

    /**
     * A strategic mount (ADR-0174): 128 m over a 130-degree half-field, every 4 ticks, at 3,200 W.
     *
     * @return the strategic tuning
     */
    public static PointDefenseTuning strategic() {
        return new PointDefenseTuning(128, 130000, 4, 30, 8, 140, 280, 420, 3200, 700);
    }

    /**
     * The tuning every mount of one class shares. {@link ComponentGrade#STANDARD} is exactly
     * {@link #defaults()}.
     *
     * @param grade the mount's class
     * @return the tuning
     */
    public static PointDefenseTuning forGrade(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> light();
            case STANDARD -> defaults();
            case CAPITAL -> capital();
            case SUPERCAPITAL -> supercapital();
            case STRATEGIC -> strategic();
        };
    }

    /**
     * Whether a mount of this class can be set to this mode. A light mount is automatic only: it
     * can be switched off, but it has no manual fire control to hand to an operator.
     *
     * @param mode the requested mode
     * @param grade the mount's class
     * @return false only for a light mount asked for {@link PointDefenseMode#MANUAL}
     */
    public static boolean modeSupported(PointDefenseMode mode, ComponentGrade grade) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(grade, "grade");
        return !(grade == ComponentGrade.LIGHT && mode == PointDefenseMode.MANUAL);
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
