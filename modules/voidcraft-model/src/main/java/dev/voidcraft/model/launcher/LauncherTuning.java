package dev.voidcraft.model.launcher;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Objects;

/**
 * Fixed per-launcher-family balance constants. Not persisted — every mount of a family shares one
 * tuning, looked up by family at the call site, exactly like {@link
 * dev.voidcraft.model.weapon.WeaponTuning}.
 *
 * @param chargeUpTicks ticks a launcher takes to arm/lock before a launch may be commanded;
 *     reserved tuning data for the component lifecycle Task 7's wiring and Task 8's {@code
 *     LauncherSystem} build on top of this pure math — {@link LauncherPowerHeatMath} does not
 *     consume it directly (see the design note on {@link LauncherPowerHeatMath#demand})
 * @param cooldownTicks ticks before another launch may be requested
 * @param heatPerLaunch heat added per launch
 * @param passiveCoolingPerTick heat removed per tick regardless of launching
 * @param warningHeat heat at or above which the alarm level becomes WARNING
 * @param trippingHeat heat at or above which the alarm level becomes CRITICAL and launching is
 *     refused
 * @param damagingHeat heat at or above which the alarm level becomes DAMAGING. It is a thermal-alarm
 *     signal only: {@code LauncherSystem.solve} applies no self-damage, and this record carries no
 *     {@code damageIntentBudgetPerTick}-equivalent to budget any with — see that method's own
 *     javadoc
 * @param arcToleranceMilliDegrees maximum angle between the mount's forward axis and a requested
 *     aim direction, in thousandths of a degree; zero means the aim must equal the forward axis
 * @param launchPowerWatts watts demanded per tick while the launcher is ready to receive a launch
 *     command
 */
public record LauncherTuning(
        int chargeUpTicks,
        int cooldownTicks,
        int heatPerLaunch,
        int passiveCoolingPerTick,
        int warningHeat,
        int trippingHeat,
        int damagingHeat,
        int arcToleranceMilliDegrees,
        int launchPowerWatts) {

    public LauncherTuning {
        requireNonNegative(chargeUpTicks, "chargeUpTicks");
        requireNonNegative(cooldownTicks, "cooldownTicks");
        requirePositive(heatPerLaunch, "heatPerLaunch");
        requireNonNegative(passiveCoolingPerTick, "passiveCoolingPerTick");
        if (!(0 < warningHeat && warningHeat < trippingHeat && trippingHeat < damagingHeat)) {
            throw new IllegalArgumentException(
                    "heat thresholds must satisfy 0 < warning < tripping < damaging");
        }
        requireNonNegative(arcToleranceMilliDegrees, "arcToleranceMilliDegrees");
        requirePositive(launchPowerWatts, "launchPowerWatts");
    }

    /**
     * A fixed torpedo tube: slow cycle, heavy warhead, zero aim tolerance (the tube fires dead
     * ahead; the torpedo's own guidance takes over after launch). Heat per launch (250) outpaces
     * passive cooling over one cooldown (100 ticks at 2/tick = 200), so sustained maximum-cadence
     * firing eventually reaches DAMAGING rather than settling at CRITICAL — the thresholds are
     * spaced the way {@code WeaponTuning.spinalDefaults()} spaces its own, for a similarly heavy,
     * slow-cycling weapon.
     *
     * <p>Reaching DAMAGING costs the tube nothing but its alarm level today: unlike
     * {@code WeaponSystem.solve}, {@code LauncherSystem.solve} applies no self-damage, because
     * {@link LauncherTuning} has no {@code damageIntentBudgetPerTick}-equivalent to budget any with.
     * CRITICAL is already a hard refusal for new launches, so a tube that gets this hot has stopped
     * firing either way.
     */
    public static LauncherTuning torpedoTubeDefaults() {
        return new LauncherTuning(60, 100, 250, 2, 300, 500, 700, 0, 400);
    }

    /**
     * A turreted missile rack: fast cycle, light heat per launch, a narrow but nonzero aim
     * tolerance before the missile's own guidance takes over. Heat per launch (40) outpaces
     * passive cooling over one cooldown (20 ticks at 1/tick = 20), so firing at the maximum
     * legal cadence accumulates heat cycle over cycle: it reaches WARNING within a few shots and
     * self-limits at CRITICAL, rather than always fully cooling between shots — mirrors {@code
     * WeaponTuning.beamDefaults()}'s reasoning for a similarly fast-cycling weapon.
     */
    public static LauncherTuning missileRackDefaults() {
        return new LauncherTuning(20, 20, 40, 1, 50, 80, 110, 5000, 200);
    }

    /**
     * The one tuning every launcher chambering a munition kind shares.
     *
     * <p>The single place a chambered kind becomes its tuning, so {@code LauncherSystem} and
     * anything that reports a launcher's readiness read the same numbers.
     *
     * @param kind the chambered munition
     * @return that family's tuning
     */
    public static LauncherTuning forKind(MunitionKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case TORPEDO -> torpedoTubeDefaults();
            case MISSILE -> missileRackDefaults();
            case NULLSTAR -> throw new IllegalArgumentException(
                    "a Nullstar is fired by a weapon mount, not chambered by a launcher");
            case FLAK -> throw new IllegalArgumentException(
                    "a flak shell is fired by a weapon mount, not chambered by a launcher");
        };
    }

    /**
     * A light launcher (Issue #271): a missile rack and nothing else, drawing 120 W where the
     * standard rack draws 200. Its cycle, heat and aim tolerance are the standard rack's.
     *
     * @return the light rack's tuning
     */
    public static LauncherTuning lightMissileRack() {
        return new LauncherTuning(20, 20, 40, 1, 50, 80, 110, 5000, 120);
    }

    /**
     * A capital launcher (Issue #271): a heavy torpedo tube drawing 900 W. Its cycle and heat are
     * the standard tube's; what it buys with the extra power is the heavy torpedo's warhead
     * ({@code ProjectileTuning.heavyTorpedoDefaults()}).
     *
     * @return the heavy tube's tuning
     */
    public static LauncherTuning heavyTorpedoTube() {
        return new LauncherTuning(60, 100, 250, 2, 300, 500, 700, 0, 900);
    }

    /**
     * A supercapital launcher (ADR-0174): a siege torpedo tube drawing 1,800 W, arming in 80 ticks and
     * cycling in 140. Heat 360 a launch against 3 a tick; thresholds scale with it.
     *
     * @return the siege tube's tuning
     */
    public static LauncherTuning siegeTorpedoTube() {
        return new LauncherTuning(80, 140, 360, 3, 430, 720, 1000, 0, 1800);
    }

    /**
     * A strategic launcher (ADR-0174): a strategic torpedo tube drawing 3,200 W, arming in 100 ticks and
     * cycling in 200.
     *
     * @return the strategic tube's tuning
     */
    public static LauncherTuning strategicTorpedoTube() {
        return new LauncherTuning(100, 200, 500, 4, 600, 1000, 1400, 0, 3200);
    }

    /**
     * Whether a launcher of this class can be chambered for this munition.
     *
     * <p>A light launcher is a missile rack only; a capital launcher is a heavy torpedo tube only, a
     * supercapital one a siege tube and a strategic one a strategic tube (ADR-0174), each torpedoes only;
     * a standard launcher takes either, as it always has.
     *
     * @param kind the munition
     * @param grade the launcher's class
     * @return true when {@link #forKind(MunitionKind, ComponentGrade)} has tuning for it
     */
    public static boolean chambers(MunitionKind kind, ComponentGrade grade) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> kind == MunitionKind.MISSILE;
            case STANDARD -> kind != MunitionKind.NULLSTAR && kind != MunitionKind.FLAK;
            case CAPITAL, SUPERCAPITAL, STRATEGIC -> kind == MunitionKind.TORPEDO;
        };
    }

    /**
     * The tuning a launcher of this class chambering this munition shares with every other.
     *
     * <p>{@link ComponentGrade#STANDARD} is exactly {@link #forKind(MunitionKind)}.
     *
     * @param kind the chambered munition
     * @param grade the launcher's class
     * @return the tuning
     * @throws IllegalArgumentException when {@link #chambers} is false; a caller checks first
     */
    public static LauncherTuning forKind(MunitionKind kind, ComponentGrade grade) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(grade, "grade");
        if (!chambers(kind, grade)) {
            throw new IllegalArgumentException("a " + grade + " launcher cannot chamber " + kind);
        }
        return switch (grade) {
            case STANDARD -> forKind(kind);
            case LIGHT -> lightMissileRack();
            case CAPITAL -> heavyTorpedoTube();
            case SUPERCAPITAL -> siegeTorpedoTube();
            case STRATEGIC -> strategicTorpedoTube();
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
