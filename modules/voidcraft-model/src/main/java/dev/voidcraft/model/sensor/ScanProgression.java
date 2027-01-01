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
 * <p>What it returns is deliberately asymmetric. The tier and the disclosed confidence are what an
 * observer may be told; the signal that produced them is not, because it is an equation whose only
 * unknowns are the target's range and emission. See {@link #disclosedConfidence(ScanTier)}.
 *
 * <p>Depth is bought twice over, with signal and with time, and neither substitutes for the other.
 * A frigate parked alongside is a bright return and still only a detection until the suite has held
 * it; a faint contact held for an hour never becomes an analysis. That is what makes a deep scan a
 * commitment rather than a consequence of being close.
 */
public final class ScanProgression {

    /**
     * The confidence each earned tier is disclosed at, before ageing.
     *
     * <p>Confidence is a function of the tier and nothing else, and that is a confidentiality
     * decision rather than a modelling one. The obvious implementation — disclose the signal that
     * earned the tier — is a leak twice over, and both halves were live before this was changed.
     *
     * <p>The signal is {@code suiteQuality × rangeFalloff × (1 − attenuation) × aspectFalloff ×
     * emissionGain}. Every term but two is a fact about the observer's own ship, which they know.
     * So a disclosed signal is an equation whose remaining unknowns are the target's range and the
     * target's emission — and confidence is not a {@code KnowledgeField}, so it passes
     * {@link DisclosureMatrix}, {@code TruthReduction} and the projection's own validator without
     * ever being checked. A bare detection would have carried a metre-accurate range where
     * {@code RANGE_BAND} grants a one-kilometre bucket, and a continuous read-out of whether the
     * target had raised shields, spun its reactor up, or started moving — three things the matrix
     * gates behind a classification and an analysis.
     *
     * <p>Deriving it from the tier alone makes both impossible rather than merely harder, because
     * the tier is already disclosed: the observer learns nothing from confidence they were not
     * already told. What is lost is the ability to distinguish a strong return from a marginal one
     * within a tier, and that is the right thing to lose — ADR-0031 defines confidence as "how far
     * the observer's believed values may have drifted", which is a statement about staleness, and
     * the projector's own ageing is what supplies it.
     *
     * <p>The exact signal is still computed and still decides which tier is earned. It stays on
     * {@link ScanReturn#signalPermille()}, which no projection carries and no codec can encode.
     */
    private static final int BASIC_CONFIDENCE_PERMILLE = 400;

    /** The confidence a classification is disclosed at. See {@link #BASIC_CONFIDENCE_PERMILLE}. */
    private static final int BETTER_CONFIDENCE_PERMILLE = 700;

    /** The confidence an analysis is disclosed at. See {@link #BASIC_CONFIDENCE_PERMILLE}. */
    private static final int DEEP_CONFIDENCE_PERMILLE = 1000;

    private ScanProgression() {
    }

    /**
     * The confidence a contact at this tier is disclosed at, before the projector ages it.
     *
     * @param tier the depth earned
     * @return the disclosable confidence, which depends on nothing but the tier
     */
    public static Confidence disclosedConfidence(ScanTier tier) {
        Objects.requireNonNull(tier, "tier");
        return new Confidence(switch (tier) {
            case NONE -> 0;
            case BASIC -> BASIC_CONFIDENCE_PERMILLE;
            case BETTER -> BETTER_CONFIDENCE_PERMILLE;
            case DEEP -> DEEP_CONFIDENCE_PERMILLE;
        });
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
        return Optional.of(new ScanReturn(tier, disclosedConfidence(tier), signalPermille));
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
     * How strongly a listening array hears a hull (plan 8.10, ADR-0184 D5): the target's own emission is the
     * whole return, so a hull doing nothing a sensor can hear returns nothing however near, and concealment
     * attenuates it as it does any return. There is no aspect loss: a listener hears all round.
     *
     * @param capability the array's envelope
     * @param suiteQualityPermille the array's quality, 0 to 1000
     * @param input the observer-relative facts about the candidate
     * @return the signal strength in permille, 0 to 1000
     */
    public static int listeningSignalPermille(
            SensorCapability capability, int suiteQualityPermille, ObservationInput input) {
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(input, "input");
        long signal = suiteQualityPermille;
        signal = signal * rangeFalloffPermille(capability, input) / 1000L;
        signal = signal * (1000L - input.attenuationPermille()) / 1000L;
        signal = signal * input.emissionPermille() / 1000L;
        return (int) Math.max(0L, Math.min(1000L, signal));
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
