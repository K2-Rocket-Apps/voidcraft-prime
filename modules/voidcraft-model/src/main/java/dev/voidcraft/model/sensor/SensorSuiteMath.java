package dev.voidcraft.model.sensor;

import dev.voidcraft.model.component.ComponentOperatingState;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns installed sensor hardware into the envelope the ship actually has this tick.
 *
 * <p>Pure arithmetic over {@link SensorArrayTuning} and {@link SensorMode}: every number it
 * produces comes from the tuning table, from the mode table, or from the array's own damage, power,
 * and heat. There is no constant here that a server operator cannot retune, which is what the
 * issue's "balance/quality remains data-driven" requires.
 *
 * <p>The suite is the best of its arrays rather than their sum, with one deliberate exception.
 * Range, arc, and depth are the best single array's, because two mediocre dishes do not see
 * further than one good one; cadence is the fastest array's, because the ship re-observes as often
 * as any one of its arrays can. Simultaneous targets add up, because each array tracks its own.
 */
public final class SensorSuiteMath {

    private SensorSuiteMath() {
    }

    /**
     * Whether this array returns anything at all.
     *
     * <p>Four independent physical reasons an array is silent, and each is a real state the rest
     * of the simulation can put it in: no power, destroyed or inoperative, damaged past its
     * tuned floor, or saturated with heat. Heat is checked against the limit rather than against
     * a margin so that {@link SensorArrayTuning#heatLimit} means exactly what it says.
     *
     * @param contribution the array
     * @return true when the array can observe
     */
    public static boolean contributes(SensorContribution contribution) {
        Objects.requireNonNull(contribution, "contribution");
        return contribution.powered()
                && contribution.operatingState() != ComponentOperatingState.DESTROYED
                && contribution.operatingState() != ComponentOperatingState.INOPERATIVE
                && contribution.healthPermille() >= contribution.tuning().minimumHealthPermille()
                && contribution.state().heat() < contribution.tuning().heatLimit();
    }

    /**
     * The best return this array can produce before range, aspect, and environment are applied.
     *
     * @param contribution the array
     * @return quality in permille, zero when the array returns nothing
     */
    public static int arrayQualityPermille(SensorContribution contribution) {
        if (!contributes(contribution)) {
            return 0;
        }
        long quality = (long) contribution.state().mode().qualityPermille()
                * contribution.healthPermille() * coolingPermille(contribution);
        return (int) Math.min(1000L, quality / 1_000_000L);
    }

    /**
     * This array's own envelope, after damage, heat, and mode.
     *
     * @param contribution the array
     * @return the envelope, empty when the array returns nothing
     */
    public static Optional<SensorCapability> arrayCapability(SensorContribution contribution) {
        if (!contributes(contribution)) {
            return Optional.empty();
        }
        SensorArrayTuning tuning = contribution.tuning();
        SensorMode mode = contribution.state().mode();
        long range = (long) tuning.baseRangeMetres() * mode.rangePermille()
                * contribution.healthPermille() * coolingPermille(contribution);
        int rangeMetres = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, range / 1_000_000_000L));
        int arcDegrees = (int) Math.max(1L, Math.min(360L,
                (long) tuning.baseArcDegrees() * mode.arcPermille() / 1000L));
        int revisit = (int) Math.max(1L,
                (long) tuning.baseRevisitIntervalTicks() * mode.revisitPermille() / 1000L);
        int deepScan = (int) Math.max(1L,
                (long) tuning.deepScanTicks() * mode.deepScanPermille() / 1000L);
        return Optional.of(new SensorCapability(
                rangeMetres,
                arcDegrees,
                shallower(tuning.bestTier(), mode.ceiling()),
                revisit,
                tuning.targetsPerArray(),
                deepScan));
    }

    /**
     * What the whole suite can do.
     *
     * @param contributions every installed array, contributing or not
     * @return the assessment, empty when no array contributes
     */
    public static Optional<SuiteAssessment> assess(List<SensorContribution> contributions) {
        Objects.requireNonNull(contributions, "contributions");
        int rangeMetres = 0;
        int arcDegrees = 0;
        ScanTier bestTier = ScanTier.NONE;
        int revisit = Integer.MAX_VALUE;
        int targets = 0;
        int deepScan = Integer.MAX_VALUE;
        int deepCapableScan = Integer.MAX_VALUE;
        int quality = 0;
        int contributing = 0;
        for (SensorContribution contribution : contributions) {
            Optional<SensorCapability> capability = arrayCapability(contribution);
            if (capability.isEmpty()) {
                continue;
            }
            SensorCapability array = capability.get();
            contributing++;
            rangeMetres = Math.max(rangeMetres, array.rangeMetres());
            arcDegrees = Math.max(arcDegrees, array.arcDegrees());
            bestTier = deeper(bestTier, array.bestTier());
            revisit = Math.min(revisit, array.revisitIntervalTicks());
            targets = saturatingSum(targets, array.maximumSimultaneousTargets());
            deepScan = Math.min(deepScan, array.deepScanTicks());
            if (array.bestTier() == ScanTier.DEEP) {
                deepCapableScan = Math.min(deepCapableScan, array.deepScanTicks());
            }
            quality = Math.max(quality, arrayQualityPermille(contribution));
        }
        if (contributing == 0) {
            return Optional.empty();
        }
        // An analysis takes as long as the fastest array that can actually produce one. Taking the
        // minimum over every array instead would let a wide passive dish, which can never earn
        // DEEP at all, shorten the time a focused array needs to.
        int analysisTicks = deepCapableScan == Integer.MAX_VALUE ? deepScan : deepCapableScan;
        return Optional.of(new SuiteAssessment(
                new SensorCapability(rangeMetres, arcDegrees, bestTier, revisit, targets, analysisTicks),
                quality,
                contributing,
                contributions.size()));
    }

    private static int coolingPermille(SensorContribution contribution) {
        int limit = contribution.tuning().heatLimit();
        int heat = Math.min(contribution.state().heat(), limit);
        return 1000 - (int) ((long) heat * 1000L / limit);
    }

    private static ScanTier deeper(ScanTier left, ScanTier right) {
        return left.atLeast(right) ? left : right;
    }

    private static ScanTier shallower(ScanTier left, ScanTier right) {
        return left.atLeast(right) ? right : left;
    }

    private static int saturatingSum(int left, int right) {
        long sum = (long) left + right;
        return (int) Math.min(Integer.MAX_VALUE, sum);
    }
}
