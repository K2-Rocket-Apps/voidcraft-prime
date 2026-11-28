package dev.voidcraft.model.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Flak-only balance a {@link WeaponTuning} has no field for (Issue #716): the shell's burst, fuse and
 * flight per class, the Capital Barrage's resource multipliers and volley geometry, and the pure
 * energy-sharing rule the burst resolver applies. Not persisted; looked up by class like
 * {@link NullstarTuning}.
 *
 * <p><b>Energy conservation is the explicit design decision here.</b> A burst never multiplies its
 * budget by the number of ships it reaches: {@link #shares} hands each target a fraction of the
 * shell's energy weighted by its distance, normalised so the total never exceeds the shell energy
 * the capacitor paid. One ship at the centre receives the whole shell; three ships in the cloud share
 * it.
 *
 * @param grade the class
 * @param shellEnergy the shell's warhead energy, equal to the mount's shot energy
 * @param burstRadiusCells the burst's reach, in cells
 * @param proximityRadiusMetres how near a foreign hull cell must come to trigger the proximity fuse
 * @param muzzleSpeedMetresPerTick the shell's constant speed; it leaves the barrel at full speed
 * @param maxRangeMetres the furthest fuse distance and the shell's flight limit
 * @param barrelLengthMetres how far ahead of the mount's centre the shell leaves the barrel
 * @param visualFragments primary fragment streaks at the Medium graphics preset (presentation only)
 */
public record FlakTuning(
        ComponentGrade grade,
        int shellEnergy,
        int burstRadiusCells,
        int proximityRadiusMetres,
        int muzzleSpeedMetresPerTick,
        int maxRangeMetres,
        double barrelLengthMetres,
        int visualFragments) {

    /** The most ships one burst may damage; beyond that, the nearest win. Bounds the resolver's work. */
    public static final int MAX_BURST_TARGETS = 4;

    /** The share weight of a target at the burst's rim, against 1.0 at its centre. */
    public static final double RIM_WEIGHT = 0.4;

    /** How long after launch before the fuse arms; a shell clears {@code CLEAR_ARM_METRES} in 2 to 3 ticks. */
    public static final int ARM_DELAY_TICKS = 3;

    /** The shortest fuse: a shell never bursts nearer its own barrel than it takes to arm. */
    public static final int MIN_FUSE_METRES = 24;

    /** Shells in a Capital Barrage. */
    public static final int BARRAGE_SHELLS = 3;

    /** Ticks between successive Barrage shells (0, 4, 8). */
    public static final int BARRAGE_STAGGER_TICKS = 4;

    /** Barrage capacitor cost, in shots: every shell is paid for. */
    public static final int BARRAGE_ENERGY_SHOTS = 3;

    /** Barrage heat, in shots' worth: a volley runs hotter than three single shots. */
    public static final int BARRAGE_HEAT_SHOTS = 4;

    /** Barrage cooldown, in tenths of the single-shot cooldown (2.5x). */
    public static final int BARRAGE_COOLDOWN_TENTHS = 25;

    /** The angular spread of the outer Barrage shells, in degrees, so the three clouds overlap. */
    public static final double BARRAGE_SPREAD_DEGREES = 1.2;

    /** How far the outer Barrage shells' fuse distances are moved along the line of fire, in metres. */
    public static final int BARRAGE_FUSE_STEP_METRES = 6;

    public FlakTuning {
        Objects.requireNonNull(grade, "grade");
        if (shellEnergy <= 0 || burstRadiusCells <= 0 || proximityRadiusMetres <= 0
                || muzzleSpeedMetresPerTick <= 0 || maxRangeMetres <= 0 || visualFragments <= 0) {
            throw new IllegalArgumentException("flak tuning values must be positive");
        }
        if (!(barrelLengthMetres > 0.0) || barrelLengthMetres > 4.0) {
            throw new IllegalArgumentException("barrelLengthMetres must be in (0, 4], got " + barrelLengthMetres);
        }
        if (proximityRadiusMetres > burstRadiusCells) {
            throw new IllegalArgumentException("a proximity fuse must not trigger outside the burst radius");
        }
    }

    /**
     * The class's flak tuning. The owner's starting targets (Issue #716): 150 / 300 / 600 EU, radius 2 /
     * 3 / 5, range 150 / 200 / 300 m, about 6 / 10 / 18 fragments.
     *
     * @param grade the class
     * @return its tuning
     */
    public static FlakTuning of(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> new FlakTuning(ComponentGrade.LIGHT, 150, 2, 1, 12, 150, 0.85, 6);
            case STANDARD -> new FlakTuning(ComponentGrade.STANDARD, 300, 3, 2, 10, 200, 1.15, 10);
            case CAPITAL -> new FlakTuning(ComponentGrade.CAPITAL, 600, 5, 3, 8, 300, 1.75, 18);
            case SUPERCAPITAL -> new FlakTuning(ComponentGrade.SUPERCAPITAL, 1_200, 6, 4, 7, 400, 2.4, 26);
            case STRATEGIC -> new FlakTuning(ComponentGrade.STRATEGIC, 2_000, 8, 5, 6, 500, 3.2, 36);
        };
    }

    /**
     * The fuse distance a shell is set to: the requested range clamped to the arming distance and the
     * class's maximum, or the maximum when nothing was requested.
     *
     * @param requestedMetres the range to the designated target along the line of fire, or NaN for none
     * @return the fuse distance, whole metres
     */
    public int fuseMetres(double requestedMetres) {
        if (!Double.isFinite(requestedMetres)) {
            return maxRangeMetres;
        }
        long rounded = Math.round(requestedMetres);
        return (int) Math.max(MIN_FUSE_METRES, Math.min(maxRangeMetres, rounded));
    }

    /**
     * A target's share weight from its distance to the burst point: 1.0 at contact, falling linearly
     * to {@link #RIM_WEIGHT} at the burst radius, zero beyond it.
     *
     * @param distanceMetres distance from the burst point to the target's anchor
     * @return the weight
     */
    public double weight(double distanceMetres) {
        if (!(distanceMetres >= 0.0) || distanceMetres > burstRadiusCells) {
            return 0.0;
        }
        return 1.0 - (1.0 - RIM_WEIGHT) * distanceMetres / burstRadiusCells;
    }

    /**
     * The residual blast radius a target is submitted with: the burst's reach left after the distance
     * to its anchor, at least one cell.
     *
     * @param distanceMetres distance from the burst point to the target's anchor
     * @return the request's blast radius, cells
     */
    public int residualRadius(double distanceMetres) {
        return Math.max(1, (int) Math.round(burstRadiusCells - Math.max(0.0, distanceMetres)));
    }

    /**
     * Splits a shell's energy across weighted targets without multiplying it: share {@code i} is
     * {@code energy * w_i / max(1, sum w)}, floored, at least 1 for any positive weight. The sum of the
     * shares never exceeds {@code energy}.
     *
     * @param energy the shell energy
     * @param weights each target's weight, in (0, 1]
     * @return each target's energy, in the same order
     */
    public static int[] shares(int energy, double[] weights) {
        Objects.requireNonNull(weights, "weights");
        if (energy <= 0) {
            throw new IllegalArgumentException("energy must be positive, got " + energy);
        }
        double total = 0.0;
        for (double weight : weights) {
            if (!(weight > 0.0) || weight > 1.0) {
                throw new IllegalArgumentException("weights must be in (0, 1], got " + weight);
            }
            total += weight;
        }
        double divisor = Math.max(1.0, total);
        int[] shares = new int[weights.length];
        int spent = 0;
        for (int i = 0; i < weights.length; i++) {
            int share = Math.max(1, (int) Math.floor(energy * weights[i] / divisor));
            share = Math.min(share, energy - spent);
            shares[i] = share;
            spent += share;
        }
        return shares;
    }

    /**
     * The Capital Barrage's resource tuning: the capital mount's tuning with three shots' capacitor
     * cost, four shots' heat and two and a half times the cooldown, so the ordinary
     * {@link WeaponPowerHeatMath#fire} refusals (cooldown, heat, charge) decide a volley exactly as they
     * decide one shot.
     *
     * @param single the mount's single-shot tuning
     * @return the volley's tuning
     * @throws IllegalArgumentException when the capacitor cannot hold a volley
     */
    public static WeaponTuning barrage(WeaponTuning single) {
        Objects.requireNonNull(single, "single");
        if (single.kind() != WeaponKind.FLAK) {
            throw new IllegalArgumentException("only a flak mount fires a barrage, got " + single.kind());
        }
        return new WeaponTuning(
                single.kind(),
                single.capacitorCapacity(),
                single.chargeRateWattsPerTick(),
                single.shotEnergyCost() * BARRAGE_ENERGY_SHOTS,
                single.cooldownTicks() * BARRAGE_COOLDOWN_TENTHS / 10,
                single.heatPerShot() * BARRAGE_HEAT_SHOTS,
                single.passiveCoolingPerTick(),
                single.warningHeat(),
                single.trippingHeat(),
                single.damagingHeat(),
                single.maxRangeCells(),
                single.arcToleranceMilliDegrees(),
                single.damageIntentBudgetPerTick());
    }

    /**
     * Whether a mount of this class may fire a Barrage: the capital cannon and every class above it
     * (ADR-0174).
     *
     * @param grade the mount's class
     * @return true for capital, supercapital and strategic
     */
    public static boolean barrageAllowed(ComponentGrade grade) {
        return grade.atLeast(ComponentGrade.CAPITAL);
    }

    /**
     * One Barrage shell's deterministic offset: its delay after the volley was committed, its heading
     * and its fuse distance.
     *
     * @param index 0, 1 or 2
     * @param delayTicks ticks after the commit tick the shell leaves the barrel
     * @param heading unit ship-local heading; the volley fans relative to the mount, so a shell that
     *     leaves the barrel ticks after the commit still flies where the turned ship's barrel points
     * @param fuseMetres fuse distance
     */
    public record BarrageShell(int index, int delayTicks, ModelVector heading, int fuseMetres) {
    }

    /**
     * The three shells of a Barrage: the centre shell on the committed heading and fuse, the outer two
     * {@link #BARRAGE_SPREAD_DEGREES} either side (one up-and-right, one down-and-left of the line of
     * fire, in the ship's own frame) with fuses {@link #BARRAGE_FUSE_STEP_METRES} beyond and short of it,
     * so the clouds overlap.
     *
     * @param heading the committed ship-local heading
     * @param fuseMetres the centre shell's fuse
     * @return the shells in firing order
     */
    public List<BarrageShell> barrageShells(ModelVector heading, int fuseMetres) {
        ModelVector forward = unit(Objects.requireNonNull(heading, "heading"));
        ModelVector helper = Math.abs(forward.y()) < 0.9 ? new ModelVector(0, 1, 0) : new ModelVector(1, 0, 0);
        ModelVector right = unit(forward.cross(helper));
        ModelVector up = unit(right.cross(forward));
        double spread = Math.tan(Math.toRadians(BARRAGE_SPREAD_DEGREES));
        List<BarrageShell> shells = new ArrayList<>(BARRAGE_SHELLS);
        shells.add(new BarrageShell(0, 0, forward, fuseMetres));
        ModelVector a = unit(forward.plus(right.scaled(spread)).plus(up.scaled(spread * 0.5)));
        shells.add(new BarrageShell(1, BARRAGE_STAGGER_TICKS, a,
                fuseMetres(fuseMetres + (double) BARRAGE_FUSE_STEP_METRES)));
        ModelVector b = unit(forward.minus(right.scaled(spread)).minus(up.scaled(spread * 0.5)));
        shells.add(new BarrageShell(2, 2 * BARRAGE_STAGGER_TICKS, b,
                fuseMetres(fuseMetres - (double) BARRAGE_FUSE_STEP_METRES)));
        return List.copyOf(shells);
    }

    private static ModelVector unit(ModelVector vector) {
        double length = vector.length();
        if (!(length > 0.0)) {
            throw new IllegalArgumentException("a heading must not be zero");
        }
        return vector.scaled(1.0 / length);
    }
}
