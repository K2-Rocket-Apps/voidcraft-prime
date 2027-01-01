package dev.voidcraft.model.sensor;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * The configured capability of one kind of sensor array, before damage, power, heat, or mode.
 *
 * <p>Everything a sweep needs to know about a piece of hardware is here, so a server can retune
 * sensors without touching the scanner: {@link SensorSuiteMath} reads this record and
 * {@link SensorMode}, and holds no numbers of its own.
 *
 * <p>Heat is carried in the same units as {@link #heatLimit} rather than as a fraction, so that
 * "how much heat does a sweep make" and "how much can this array hold" are comparable without a
 * conversion. The two numbers are read together constantly — a mode is sustainable exactly when its
 * per-sweep heat is no more than {@link #coolingPerTick} times the interval between its sweeps —
 * and a fraction of a limit would hide that relationship behind arithmetic.
 *
 * @param baseRangeMetres how far an undamaged, cool, {@link SensorMode#ACTIVE} array reaches
 * @param baseArcDegrees the full cone an undamaged array covers, 1 to 360
 * @param bestTier the deepest tier this hardware can earn in any mode
 * @param baseRevisitIntervalTicks how often an {@link SensorMode#ACTIVE} array re-observes a target
 * @param targetsPerArray how many targets one array can hold at once, positive
 * @param deepScanTicks how long an {@link SensorMode#ACTIVE} array must hold a target to analyse it
 * @param heatPerSweep heat added by one {@link SensorMode#ACTIVE} sweep
 * @param coolingPerTick heat shed each tick, positive so an array always recovers eventually
 * @param heatLimit the heat at which the array stops returning anything until it cools
 * @param powerDrawWatts what the array draws while it is powered, non-negative
 * @param minimumHealthPermille the health below which the array returns nothing, 0 to 1000
 * @param estimatePermille how wide this array's position estimate is, in thousandths of the estimate the sweep makes
 *     from range and tier alone, 1 to 1000. The search and survey arrays make that estimate (1000); a fire-control
 *     array (plan 6.3) narrows it. It changes where a contact is believed to be, never what tier it earns, and it
 *     stays server-side with the estimate it shapes
 */
public record SensorArrayTuning(
        int baseRangeMetres,
        int baseArcDegrees,
        ScanTier bestTier,
        int baseRevisitIntervalTicks,
        int targetsPerArray,
        int deepScanTicks,
        int heatPerSweep,
        int coolingPerTick,
        int heatLimit,
        int powerDrawWatts,
        int minimumHealthPermille,
        int estimatePermille) {

    public SensorArrayTuning {
        if (baseRangeMetres < 1) {
            throw new IllegalArgumentException("base range must be positive, got " + baseRangeMetres);
        }
        if (baseArcDegrees < 1 || baseArcDegrees > 360) {
            throw new IllegalArgumentException("base arc must be 1..360, got " + baseArcDegrees);
        }
        if (bestTier == null) {
            throw new NullPointerException("bestTier");
        }
        if (bestTier == ScanTier.NONE) {
            throw new IllegalArgumentException("an array that can earn nothing is not a sensor");
        }
        if (baseRevisitIntervalTicks < 1) {
            throw new IllegalArgumentException(
                    "base revisit interval must be positive, got " + baseRevisitIntervalTicks);
        }
        if (targetsPerArray < 1) {
            throw new IllegalArgumentException(
                    "an array must hold at least one target, got " + targetsPerArray);
        }
        if (deepScanTicks < 1) {
            throw new IllegalArgumentException("deep scan time must be positive, got " + deepScanTicks);
        }
        if (heatPerSweep < 0) {
            throw new IllegalArgumentException("heat per sweep must not be negative, got " + heatPerSweep);
        }
        if (coolingPerTick < 1) {
            throw new IllegalArgumentException(
                    "an array that never cools is a permanent failure, got " + coolingPerTick);
        }
        if (heatLimit < 1) {
            throw new IllegalArgumentException("heat limit must be positive, got " + heatLimit);
        }
        if (powerDrawWatts < 0) {
            throw new IllegalArgumentException("power draw must not be negative, got " + powerDrawWatts);
        }
        if (minimumHealthPermille < 0 || minimumHealthPermille > 1000) {
            throw new IllegalArgumentException(
                    "minimum health must be 0..1000 permille, got " + minimumHealthPermille);
        }
        if (estimatePermille < 1 || estimatePermille > 1000) {
            throw new IllegalArgumentException(
                    "estimate must be 1..1000 permille, got " + estimatePermille);
        }
    }

    /**
     * A tuning row that makes the sweep's own estimate, as every array before the fire-control array did.
     *
     * @param baseRangeMetres how far an undamaged, cool, {@link SensorMode#ACTIVE} array reaches
     * @param baseArcDegrees the full cone an undamaged array covers, 1 to 360
     * @param bestTier the deepest tier this hardware can earn in any mode
     * @param baseRevisitIntervalTicks how often an {@link SensorMode#ACTIVE} array re-observes a target
     * @param targetsPerArray how many targets one array can hold at once, positive
     * @param deepScanTicks how long an {@link SensorMode#ACTIVE} array must hold a target to analyse it
     * @param heatPerSweep heat added by one {@link SensorMode#ACTIVE} sweep
     * @param coolingPerTick heat shed each tick, positive
     * @param heatLimit the heat at which the array stops returning anything until it cools
     * @param powerDrawWatts what the array draws while it is powered, non-negative
     * @param minimumHealthPermille the health below which the array returns nothing, 0 to 1000
     */
    public SensorArrayTuning(
            int baseRangeMetres,
            int baseArcDegrees,
            ScanTier bestTier,
            int baseRevisitIntervalTicks,
            int targetsPerArray,
            int deepScanTicks,
            int heatPerSweep,
            int coolingPerTick,
            int heatLimit,
            int powerDrawWatts,
            int minimumHealthPermille) {
        this(baseRangeMetres, baseArcDegrees, bestTier, baseRevisitIntervalTicks, targetsPerArray, deepScanTicks,
                heatPerSweep, coolingPerTick, heatLimit, powerDrawWatts, minimumHealthPermille, 1000);
    }

    /**
     * This hardware built in a class (Issue #271).
     *
     * <p>{@link ComponentGrade#STANDARD} is this tuning, unchanged. A light array reaches six
     * tenths as far, holds half as many targets (at least one) and earns one tier less than the
     * standard array at best (never less than {@link ScanTier#BASIC}: an array that can earn
     * nothing is not a sensor). A capital array reaches half again as far and holds twice as many
     * targets. Arc, cadence, analysis time, heat and draw are the hardware's own in every class,
     * so every mode that is sustainable on the standard array is sustainable on its variants. The
     * estimate term is the hardware's own in every class too.
     *
     * @param grade the array's class
     * @return the tuning that class runs
     */
    public SensorArrayTuning inClass(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case STANDARD -> this;
            case LIGHT -> new SensorArrayTuning(
                    ComponentGrade.scale(baseRangeMetres, rangePermille(grade), 1),
                    baseArcDegrees,
                    bestTier == ScanTier.BASIC ? ScanTier.BASIC : bestTier.shallower(),
                    baseRevisitIntervalTicks,
                    ComponentGrade.scale(targetsPerArray, targetsPermille(grade), 1),
                    deepScanTicks,
                    heatPerSweep,
                    coolingPerTick,
                    heatLimit,
                    powerDrawWatts,
                    minimumHealthPermille,
                    estimatePermille);
            case CAPITAL -> new SensorArrayTuning(
                    ComponentGrade.scale(baseRangeMetres, rangePermille(grade), 1),
                    baseArcDegrees,
                    bestTier,
                    baseRevisitIntervalTicks,
                    ComponentGrade.scale(targetsPerArray, targetsPermille(grade), 1),
                    deepScanTicks,
                    heatPerSweep,
                    coolingPerTick,
                    heatLimit,
                    powerDrawWatts,
                    minimumHealthPermille,
                    estimatePermille);
            // ADR-0174: the two classes above capital reach three and six times as far and pay for it in
            // draw and heat; cooling rises with heat so every mode's duty cycle still closes.
            case SUPERCAPITAL, STRATEGIC -> new SensorArrayTuning(
                    ComponentGrade.scale(baseRangeMetres, rangePermille(grade), 1),
                    baseArcDegrees,
                    bestTier,
                    baseRevisitIntervalTicks,
                    ComponentGrade.scale(targetsPerArray, targetsPermille(grade), 1),
                    deepScanTicks,
                    ComponentGrade.scale(heatPerSweep, thermalPermille(grade), 1),
                    ComponentGrade.scale(coolingPerTick, thermalPermille(grade), 1),
                    ComponentGrade.scale(heatLimit, thermalPermille(grade), 1),
                    ComponentGrade.scale(powerDrawWatts, powerPermille(grade), 1),
                    minimumHealthPermille,
                    estimatePermille);
        };
    }

    /**
     * An array's heat per sweep, cooling and heat limit in a class, in thousandths of the hardware's own.
     *
     * @param grade the class
     * @return 1000 through capital, 2000 supercapital, 3000 strategic
     */
    public static int thermalPermille(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT, STANDARD, CAPITAL -> 1000;
            case SUPERCAPITAL -> 2000;
            case STRATEGIC -> 3000;
        };
    }

    /**
     * An array's power draw in a class, in thousandths of the hardware's own.
     *
     * @param grade the class
     * @return 1000 through capital, 4000 supercapital, 10000 strategic
     */
    public static int powerPermille(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT, STANDARD, CAPITAL -> 1000;
            case SUPERCAPITAL -> 4000;
            case STRATEGIC -> 10000;
        };
    }

    /**
     * How far an array of a class reaches, in thousandths of the standard array's reach.
     *
     * @param grade the class
     * @return 600 light, 1000 standard, 1500 capital, 3000 supercapital, 6000 strategic
     */
    public static int rangePermille(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> 600;
            case STANDARD -> 1000;
            case CAPITAL -> 1500;
            case SUPERCAPITAL -> 3000;
            case STRATEGIC -> 6000;
        };
    }

    /**
     * How many targets an array of a class holds, in thousandths of the standard array's count.
     *
     * @param grade the class
     * @return 500 light, 1000 standard, 2000 capital, 3000 supercapital, 4000 strategic
     */
    public static int targetsPermille(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> 500;
            case STANDARD -> 1000;
            case CAPITAL -> 2000;
            case SUPERCAPITAL -> 3000;
            case STRATEGIC -> 4000;
        };
    }
}
