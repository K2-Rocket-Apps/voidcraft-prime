package dev.voidcraft.model.sensor;

import java.util.Objects;
import java.util.Optional;

/**
 * Decides what one sweep against one candidate earns.
 *
 * <p>This is the function Issue #34 named and deliberately did not write: it turns an
 * {@link ObservationInput} and a {@link SensorCapability} into a tier and a confidence. Everything
 * it reads is either the observing suite's own state or the observer-relative geometry of the
 * candidate. It never touches the target's truth — {@code ShipTruth} is not even a parameter — so
 * a sweep cannot see further because of something about the ship it is sweeping, and two candidates
 * that present identical geometry are indistinguishable to it.
 *
 * <p>Depth is bought twice over, with signal and with time, and neither substitutes for the other.
 * A frigate parked alongside is a bright return and still only a detection until the suite has held
 * it; a faint contact held for an hour never becomes an analysis. That is what makes a deep scan a
 * commitment rather than a consequence of being close.
 */
public final class ScanProgression {

    private ScanProgression() {
    }

    /**
     * What this sweep earns against this candidate.
     *
     * @param capability the observing suite's envelope
     * @param suiteQualityPermille the best return the suite can produce, 0 to 1000
     * @param input the observer-relative facts about the candidate
     * @param thresholds the configured floors
     * @return the return, empty when nothing was detected
     */
    public static Optional<ScanReturn> evaluate(
            SensorCapability capability,
            int suiteQualityPermille,
            ObservationInput input,
            ScanThresholds thresholds) {
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(thresholds, "thresholds");
        if (suiteQualityPermille < 0 || suiteQualityPermille > 1000) {
            throw new IllegalArgumentException(
                    "suite quality must be 0..1000 permille, got " + suiteQualityPermille);
        }
        if (!input.withinEnvelope(capability)) {
            return Optional.empty();
        }
        int signal = signalPermille(capability, suiteQualityPermille, input, thresholds);
        return tierFor(capability, signal, input.heldTicks(), thresholds);
    }

    /**
     * What a return of a given strength earns for an observer who has held the target this long.
     *
     * <p>Split out from {@link #evaluate} because a ship's arrays are shared by its whole crew: the
     * geometry and the signal are the same for everyone aboard, and only the held time differs. A
     * sweep computes the signal once and asks this question once per observer, rather than
     * re-deriving the geometry for each seat.
     *
     * @param capability the observing suite's envelope
     * @param signalPermille the strength of the return, 0 to 1000
     * @param heldTicks how long this observer has continuously held the target, non-negative
     * @param thresholds the configured floors
     * @return the return, empty when the signal is below the detection floor
     */
    public static Optional<ScanReturn> tierFor(
            SensorCapability capability, int signalPermille, int heldTicks, ScanThresholds thresholds) {
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(thresholds, "thresholds");
        if (signalPermille < 0 || signalPermille > 1000) {
            throw new IllegalArgumentException(
                    "signal must be 0..1000 permille, got " + signalPermille);
        }
        if (heldTicks < 0) {
            throw new IllegalArgumentException("held ticks must not be negative, got " + heldTicks);
        }
        if (signalPermille < thresholds.basicFloorPermille()) {
            return Optional.empty();
        }
        ScanTier earned = ScanTier.BASIC;
        if (signalPermille >= thresholds.betterFloorPermille()
                && heldTicks >= thresholds.betterHoldTicks()) {
            earned = ScanTier.BETTER;
        }
        if (signalPermille >= thresholds.deepFloorPermille()
                && heldTicks >= capability.deepScanTicks()) {
            earned = ScanTier.DEEP;
        }
        ScanTier attainable = capability.attainableTier(heldTicks);
        ScanTier tier = earned.atLeast(attainable) ? attainable : earned;
        return Optional.of(new ScanReturn(tier, new Confidence(signalPermille), signalPermille));
    }

    /**
     * How strong this return is, before any threshold is applied.
     *
     * @param capability the observing suite's envelope
     * @param suiteQualityPermille the best return the suite can produce, 0 to 1000
     * @param input the observer-relative facts about the candidate
     * @param thresholds the configured falloffs
     * @return the signal strength in permille, 0 to 1000
     */
    public static int signalPermille(
            SensorCapability capability,
            int suiteQualityPermille,
            ObservationInput input,
            ScanThresholds thresholds) {
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(thresholds, "thresholds");
        long signal = suiteQualityPermille;
        signal = signal * rangeFalloffPermille(capability, input) / 1000L;
        signal = signal * (1000L - input.attenuationPermille()) / 1000L;
        signal = signal * aspectFalloffPermille(capability, input, thresholds) / 1000L;
        long gain = 1000L + (long) input.emissionPermille() * thresholds.emissionGainPermille() / 1000L;
        return (int) Math.max(0L, Math.min(1000L, signal * gain / 1000L));
    }

    /**
     * Signal falls linearly to nothing at the edge of the envelope, so the stated range is the
     * range at which the suite stops working rather than the range at which it starts struggling.
     */
    private static long rangeFalloffPermille(SensorCapability capability, ObservationInput input) {
        long consumed = Math.round(input.rangeMetres() * 1000.0 / capability.rangeMetres());
        return Math.max(0L, 1000L - consumed);
    }

    /**
     * A target off the boresight is harder to resolve, but never impossible inside the arc: the
     * edge keeps {@link ScanThresholds#edgeAspectPermille} of a head-on return rather than zero,
     * because an arc whose edge returned nothing would be a narrower arc wearing a wider number.
     */
    private static long aspectFalloffPermille(
            SensorCapability capability, ObservationInput input, ScanThresholds thresholds) {
        double halfArc = capability.arcDegrees() / 2.0;
        if (halfArc <= 0.0) {
            return thresholds.edgeAspectPermille();
        }
        long loss = Math.round(
                (1000.0 - thresholds.edgeAspectPermille()) * input.aspectDegrees() / halfArc);
        return Math.max(thresholds.edgeAspectPermille(), 1000L - loss);
    }
}
