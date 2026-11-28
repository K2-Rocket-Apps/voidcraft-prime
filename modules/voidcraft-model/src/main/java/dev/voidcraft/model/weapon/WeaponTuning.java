package dev.voidcraft.model.weapon;

import dev.voidcraft.model.component.ComponentGrade;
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
     * How far a capital turret or phaser array reaches, in cells (ADR-0095 D8). It was 192, a standard mount's
     * reach and a half, and a capital hull is 523 m long: a ship 250 m off the USS Cosco's bow was out of reach
     * of every energy mount she has, and the owner, aboard her with the Endeavour on the forward viewscreen,
     * saw her fire nothing. A capital mount now reaches most of her own length, so her bow arrays reach past
     * her bow wherever she is fought from.
     */
    public static final int CAPITAL_REACH_CELLS = 480;

    /** How far a capital spinal mount reaches, in cells (ADR-0095 D8): a spinal mount outreaches her arrays. */
    public static final int CAPITAL_SPINAL_REACH_CELLS = 800;

    /** A supercapital turret's or array's reach (ADR-0174): a fifth beyond capital. */
    public static final int SUPERCAPITAL_REACH_CELLS = 560;

    /** A strategic turret's or array's reach (ADR-0174). */
    public static final int STRATEGIC_REACH_CELLS = 640;

    /** A supercapital spinal mount's reach (ADR-0174). */
    public static final int SUPERCAPITAL_SPINAL_REACH_CELLS = 960;

    /** A strategic spinal mount's reach (ADR-0174). */
    public static final int STRATEGIC_SPINAL_REACH_CELLS = 1120;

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
            case PHASER_ARRAY -> phaserArrayDefaults();
            case NULLSTAR -> nullstarDefaults();
            case FLAK -> flakDefaults();
        };
    }

    /**
     * A standard phaser array (Issue #272, ADR-0071): a lighter shot than the turret's, on a slightly slower
     * cycle, bought back by a 75-degree half-arc the server aims at the seat's designation: an array is a strip
     * on the hull that fires from wherever along it bears, so it covers most of the half-space its face looks
     * into (Issue #279's round of owner fixes, ADR-0090). Twenty percent less energy a shot than the standard
     * turret (200 against 250) is the price of the arc: a phaser engages what a turret would need the ship
     * turned for, and a turret on the right bearing still hits harder. Heat follows the turret's pattern — 35 a
     * shot against one a tick of cooling over a 24-tick cycle climbs 11 a cycle to WARNING at 50 — so a phaser
     * held on the trigger self-limits exactly as a turret does.
     *
     * @return the standard phaser array tuning
     */
    public static WeaponTuning phaserArrayDefaults() {
        return new WeaponTuning(WeaponKind.PHASER_ARRAY, 800, 160, 200, 24, 35, 1, 50, 80, 110, 128, 75_000, 4);
    }

    /**
     * A light phaser array (Issue #272): three fifths of the standard array's capacitor, charge and
     * shot, a light hull's shorter reach, and a 60-degree half-arc. Cycle and heat are the standard
     * array's, so a light array fires as often and simply hits for less, as a light turret does.
     *
     * @return the light phaser array tuning
     */
    public static WeaponTuning lightPhaserArray() {
        return new WeaponTuning(WeaponKind.PHASER_ARRAY, 480, 96, 120, 24, 35, 1, 50, 80, 110, 96, 60_000, 4);
    }

    /**
     * A capital phaser array (Issue #272): two and a half times the standard array's capacitor,
     * charge and shot, on a longer cycle and a capital hull's reach ({@link #CAPITAL_REACH_CELLS}), with a
     * 90-degree half-arc: the whole half-space
     * its face looks into, so a strip of them round a capital hull bears on a ship on any side, and the
     * own-hull interlock decides which part of the strip has the clear line (ADR-0090). Heat scales with the
     * shot as the capital turret's does — 70 a shot against three a tick over a 28-tick cycle — with
     * thresholds three times the standard's, so one shot reads NOMINAL.
     *
     * @return the capital phaser array tuning
     */
    public static WeaponTuning capitalPhaserArray() {
        return new WeaponTuning(WeaponKind.PHASER_ARRAY, 2000, 400, 500, 28, 70, 3, 150, 240, 330,
                CAPITAL_REACH_CELLS, 90_000, 4);
    }

    /**
     * A light beam turret (Issue #271): a smaller capacitor charged more slowly for a lighter
     * shot, and a shorter reach. Its cycle, heat and aim tolerance are the standard turret's, so
     * a light mount fires as often as a standard one and simply hits for less.
     *
     * @return the light beam tuning
     */
    public static WeaponTuning lightBeam() {
        return new WeaponTuning(WeaponKind.BEAM, 600, 120, 150, 20, 40, 1, 50, 80, 110, 96, 5000, 4);
    }

    /**
     * A capital beam turret (Issue #271): two and a half times the standard turret's capacitor,
     * charge rate and shot, a slower cycle, a capital hull's reach ({@link #CAPITAL_REACH_CELLS}) and a wider
     * aim tolerance. Its heat
     * scales with the shot — 80 per shot against 3 per tick of cooling over a 24-tick cycle
     * accumulates 8 a cycle, the same slow climb to WARNING the standard turret has — and its
     * thresholds scale with the heat, three times the standard's.
     *
     * @return the capital beam tuning
     */
    public static WeaponTuning capitalBeam() {
        return new WeaponTuning(WeaponKind.BEAM, 2500, 500, 625, 24, 80, 3, 150, 240, 330, CAPITAL_REACH_CELLS, 8000,
                4);
    }

    /**
     * A capital spinal mount (Issue #271): a triple-strength shot on a longer cycle, reaching
     * {@link #CAPITAL_SPINAL_REACH_CELLS}.
     *
     * <p>Issue #271 proposed the shot, cycle, heat, cooling and range; the thresholds are this
     * class's own. The standard spinal thresholds (300/500/700) sit below one capital shot's 600
     * heat, so every shot would have read CRITICAL and refused the next fire for a reason no crew
     * could act on. They are scaled by the same 2.4 the heat per shot is, to 720/1200/1680, so one
     * shot is NOMINAL; at 6 per tick over a 140-tick cycle a capital spinal sheds more than it
     * makes, which is the point of a capital mount's heavier cooling.
     *
     * @return the capital spinal tuning
     */
    public static WeaponTuning capitalSpinal() {
        return new WeaponTuning(WeaponKind.SPINAL, 12000, 1200, 12000, 140, 600, 6, 720, 1200, 1680,
                CAPITAL_SPINAL_REACH_CELLS, 0, 4);
    }

    /**
     * A light Nullstar launcher: 20_000 EU locked into one warhead, a 120-tick cycle, and a short
     * reach suited to a light hull. Heat per shot (200) sits below WARNING (300), so one shot reads
     * NOMINAL; passive cooling of 4 over the cooldown sheds most of the heat before the next fire.
     *
     * @return the light Nullstar tuning
     */
    public static WeaponTuning lightNullstar() {
        return new WeaponTuning(
                WeaponKind.NULLSTAR, 20_000, 400, 20_000, 120, 200, 4, 300, 500, 700, 256, 5000, 4);
    }

    /**
     * A standard Nullstar launcher: 60_000 EU, a 200-tick cycle, and a mid reach. Heat 250 against
     * WARNING 400 keeps one shot NOMINAL.
     *
     * @return the standard Nullstar tuning
     */
    public static WeaponTuning nullstarDefaults() {
        return new WeaponTuning(
                WeaponKind.NULLSTAR, 60_000, 750, 60_000, 200, 250, 4, 400, 650, 900, 384, 3000, 4);
    }

    /**
     * A capital Nullstar launcher, rebalanced by the owner's five-class request (ADR-0174 D6): 100_000 EU
     * (was 250_000, which is now the strategic round), a 280-tick cycle and a 480-cell reach. Heat 330
     * against WARNING 450 keeps one shot NOMINAL; cooling of 6 over the cycle sheds it before the next fire.
     *
     * @return the capital Nullstar tuning
     */
    public static WeaponTuning capitalNullstar() {
        return new WeaponTuning(
                WeaponKind.NULLSTAR, 100_000, 1_200, 100_000, 280, 330, 6, 450, 725, 1000, 480, 2000, 4);
    }

    /**
     * A supercapital Nullstar launcher (ADR-0174): 175_000 EU, between capital and strategic, a 320-tick
     * cycle and a 528-cell reach. Heat 370 against WARNING 480 keeps one shot NOMINAL.
     *
     * @return the supercapital Nullstar tuning
     */
    public static WeaponTuning supercapitalNullstar() {
        return new WeaponTuning(
                WeaponKind.NULLSTAR, 175_000, 1_900, 175_000, 320, 370, 7, 480, 770, 1060, 528, 2000, 4);
    }

    /**
     * A strategic Nullstar launcher (ADR-0174): 250_000 EU, the round the capital launcher fired before the
     * rebalance, inherited whole: its 350-tick cycle, heat, cooling and 576-cell reach, the longest.
     *
     * @return the strategic Nullstar tuning
     */
    public static WeaponTuning strategicNullstar() {
        return new WeaponTuning(
                WeaponKind.NULLSTAR, 250_000, 2_500, 250_000, 350, 400, 8, 500, 800, 1100, 576, 2000, 4);
    }

    /**
     * A light flak cannon (Issue #716): a 150 EU shell every 20 ticks (one second) out to 150 m, on a
     * 70-degree half-arc. The capacitor holds two shells and the 40 W charge refills one in four
     * ticks, so the light cannon is cheap to feed. Heat 24 a shot against 1 a tick of cooling over its
     * 20-tick cycle climbs 4 a cycle: sustained fire reaches WARNING (50) after about a dozen shells and
     * self-limits at CRITICAL (80), as a turret does.
     *
     * @return the light flak tuning
     */
    public static WeaponTuning lightFlak() {
        return new WeaponTuning(WeaponKind.FLAK, 300, 40, 150, 20, 24, 1, 50, 80, 110, 150, 70_000, 4);
    }

    /**
     * A standard flak cannon (Issue #716): a 300 EU shell every 40 ticks out to 200 m on a 60-degree
     * half-arc. Heat 50 a shot against 40 shed over a cycle climbs 10 a cycle to WARNING at 100.
     *
     * @return the standard flak tuning
     */
    public static WeaponTuning flakDefaults() {
        return new WeaponTuning(WeaponKind.FLAK, 600, 60, 300, 40, 50, 1, 100, 160, 220, 200, 60_000, 4);
    }

    /**
     * A capital flak cannon (Issue #716): a 600 EU shell every 60 ticks out to 300 m on a 55-degree
     * half-arc. The capacitor holds exactly one Barrage ({@link FlakTuning#barrage}: three shells,
     * 1,800 EU). A single shell's 90 heat is shed inside its own cycle (2 a tick over 60 ticks). A
     * Barrage's 360 lands at WARNING (240) and its 150-tick cooldown sheds only 300, so Barrages
     * held at the fastest legal cadence climb 60 a volley: the fourth lands CRITICAL (400) and the
     * fifth crosses DAMAGING (560), where the mount takes real overheat damage.
     *
     * @return the capital flak tuning
     */
    public static WeaponTuning capitalFlak() {
        return new WeaponTuning(WeaponKind.FLAK, 1_800, 150, 600, 60, 90, 2, 240, 400, 560, 300, 55_000, 4);
    }

    /**
     * A supercapital beam turret (ADR-0174): 2,000 a shot from an 8,000 capacitor at 1,400 W, a 28-tick
     * cycle and a narrower 6-degree aim tolerance, so a heavier turret trades traverse for weight of fire.
     * 200 heat a shot against 6 a tick sheds 168 a cycle: sustained fire climbs 32 a cycle to WARNING (400).
     *
     * @return the supercapital beam tuning
     */
    public static WeaponTuning supercapitalBeam() {
        return new WeaponTuning(WeaponKind.BEAM, 8_000, 1_400, 2_000, 28, 200, 6, 400, 640, 880,
                SUPERCAPITAL_REACH_CELLS, 6000, 4);
    }

    /**
     * A strategic beam turret (ADR-0174): 6,000 a shot from a 24,000 capacitor at 3,800 W, a 34-tick cycle
     * and a 5-degree tolerance. 400 heat a shot against 10 a tick climbs 60 a cycle to WARNING (800).
     *
     * @return the strategic beam tuning
     */
    public static WeaponTuning strategicBeam() {
        return new WeaponTuning(WeaponKind.BEAM, 24_000, 3_800, 6_000, 34, 400, 10, 800, 1280, 1760,
                STRATEGIC_REACH_CELLS, 5000, 4);
    }

    /**
     * A supercapital phaser array (ADR-0174): 1,400 a shot from a 5,600 capacitor at 1,000 W on a 30-tick
     * cycle, keeping the capital array's whole-half-space 90-degree arc: an array stays the wide-arc
     * sustained weapon and a turret the heavier, narrower one.
     *
     * @return the supercapital phaser array tuning
     */
    public static WeaponTuning supercapitalPhaserArray() {
        return new WeaponTuning(WeaponKind.PHASER_ARRAY, 5_600, 1_000, 1_400, 30, 110, 3, 330, 530, 730,
                SUPERCAPITAL_REACH_CELLS, 90_000, 4);
    }

    /**
     * A strategic phaser array (ADR-0174): 3,600 a shot from a 14,400 capacitor at 2,400 W on a 32-tick
     * cycle, 90-degree arc.
     *
     * @return the strategic phaser array tuning
     */
    public static WeaponTuning strategicPhaserArray() {
        return new WeaponTuning(WeaponKind.PHASER_ARRAY, 14_400, 2_400, 3_600, 32, 160, 4, 480, 770, 1060,
                STRATEGIC_REACH_CELLS, 90_000, 4);
    }

    /**
     * A supercapital spinal mount (ADR-0174): 36,000 a shot at 3,000 W on a 180-tick cycle. 900 heat a shot
     * against 8 a tick sheds 1,440 a cycle, so one shot is NOMINAL and a cycle ends cooler than it began.
     *
     * @return the supercapital spinal tuning
     */
    public static WeaponTuning supercapitalSpinal() {
        return new WeaponTuning(WeaponKind.SPINAL, 36_000, 3_000, 36_000, 180, 900, 8, 1080, 1800, 2520,
                SUPERCAPITAL_SPINAL_REACH_CELLS, 0, 4);
    }

    /**
     * A strategic spinal mount (ADR-0174): 96,000 a shot at 7,500 W on a 240-tick cycle.
     *
     * @return the strategic spinal tuning
     */
    public static WeaponTuning strategicSpinal() {
        return new WeaponTuning(WeaponKind.SPINAL, 96_000, 7_500, 96_000, 240, 1200, 10, 1440, 2400, 3360,
                STRATEGIC_SPINAL_REACH_CELLS, 0, 4);
    }

    /**
     * A supercapital flak cannon (ADR-0174): a 1,200 EU shell every 70 ticks out to 400 m on a 50-degree
     * half-arc; the capacitor holds one Barrage and a third. 150 heat a shot against 3 a tick sheds 210 a
     * cycle, so single shells never accumulate; Barrages do.
     *
     * @return the supercapital flak tuning
     */
    public static WeaponTuning supercapitalFlak() {
        return new WeaponTuning(WeaponKind.FLAK, 4_800, 320, 1_200, 70, 150, 3, 400, 660, 920, 400, 50_000, 4);
    }

    /**
     * A strategic flak cannon (ADR-0174): a 2,000 EU shell every 80 ticks out to 500 m on a 45-degree
     * half-arc.
     *
     * @return the strategic flak tuning
     */
    public static WeaponTuning strategicFlak() {
        return new WeaponTuning(WeaponKind.FLAK, 9_600, 560, 2_000, 80, 220, 4, 560, 920, 1280, 500, 45_000, 4);
    }

    /**
     * Whether a mount of this kind is built in this class. A spinal mount is too large for a
     * light hull, so it has no light class.
     *
     * @param kind the mount's family
     * @param grade the class
     * @return true when {@link #forKind(WeaponKind, ComponentGrade)} has tuning for it
     */
    public static boolean supports(WeaponKind kind, ComponentGrade grade) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(grade, "grade");
        return !(kind == WeaponKind.SPINAL && grade == ComponentGrade.LIGHT);
    }

    /**
     * The tuning one mount of a kind and class shares with every other of the same.
     *
     * <p>{@link ComponentGrade#STANDARD} is exactly {@link #forKind(WeaponKind)}: every mount that
     * predates classes keeps the numbers it had.
     *
     * @param kind the mount's family
     * @param grade the mount's class
     * @return that family's tuning in that class
     * @throws IllegalArgumentException for a class the kind is not built in; the component
     *     registry refuses such a mount before any system could ask
     */
    public static WeaponTuning forKind(WeaponKind kind, ComponentGrade grade) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(grade, "grade");
        if (!supports(kind, grade)) {
            throw new IllegalArgumentException("no " + grade + " class of " + kind + " mount exists");
        }
        return switch (grade) {
            case STANDARD -> forKind(kind);
            case LIGHT -> switch (kind) {
                case PHASER_ARRAY -> lightPhaserArray();
                case BEAM -> lightBeam();
                case NULLSTAR -> lightNullstar();
                case FLAK -> lightFlak();
                case SPINAL -> throw new IllegalArgumentException(
                        "no " + grade + " class of " + kind + " mount exists");
            };
            case CAPITAL -> switch (kind) {
                case BEAM -> capitalBeam();
                case SPINAL -> capitalSpinal();
                case PHASER_ARRAY -> capitalPhaserArray();
                case NULLSTAR -> capitalNullstar();
                case FLAK -> capitalFlak();
            };
            case SUPERCAPITAL -> switch (kind) {
                case BEAM -> supercapitalBeam();
                case SPINAL -> supercapitalSpinal();
                case PHASER_ARRAY -> supercapitalPhaserArray();
                case NULLSTAR -> supercapitalNullstar();
                case FLAK -> supercapitalFlak();
            };
            case STRATEGIC -> switch (kind) {
                case BEAM -> strategicBeam();
                case SPINAL -> strategicSpinal();
                case PHASER_ARRAY -> strategicPhaserArray();
                case NULLSTAR -> strategicNullstar();
                case FLAK -> strategicFlak();
            };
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
