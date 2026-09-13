package dev.voidcraft.model.sensor;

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
        int minimumHealthPermille) {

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
    }
}
