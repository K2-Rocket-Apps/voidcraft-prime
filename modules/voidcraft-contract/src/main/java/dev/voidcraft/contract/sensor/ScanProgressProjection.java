package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.Objects;

/**
 * What a Science console shows about a scan in progress, beside the contact itself.
 *
 * <p>{@code ContactProjection} already carries the contact's tier, confidence, age, and disclosed
 * facts. What it cannot carry is the two things an operator running a scan actually wants: how far
 * through it they are, and how wide the uncertainty around the plot is. Both are here, and both are
 * built exclusively out of things the observer already owns.
 *
 * <p>That constraint is the whole design, and it is worth being explicit about why. Progress is
 * derived from how long <em>this</em> observer has held the contact and how long <em>their</em>
 * suite needs — their own clock and their own hardware. The deepest reachable tier is a fact about
 * the arrays on their own hull. And the uncertainty band is computed from the tier and confidence
 * already disclosed on the contact, by {@link #uncertaintyBandOf}, which is a pure function of
 * those two.
 *
 * <p>A metre-valued position sigma was the obvious alternative and is the one thing this
 * deliberately does not carry. The server's own sigma grows with range, so a client handed it could
 * invert it and recover the exact distance to the target — which is precisely what
 * {@code RANGE_BAND} exists to withhold, and it would have arrived through the field meant to
 * express humility about the estimate. Banding a range-derived sigma only narrows that leak rather
 * than closing it, because the band still moves when range moves. Deriving it from disclosed
 * quantities instead makes the leak structurally impossible: two contacts at wildly different
 * ranges with the same tier and confidence report the same band, and the band tells a client
 * nothing it was not already told.
 *
 * @param contact the observer's opaque handle on the contact
 * @param tier the depth currently held
 * @param deepestReachable the deepest tier this observer's own arrays can ever earn
 * @param progressPermille how far towards the next tier this observer is, 0 to 1000
 * @param uncertaintyBand which band the plot's uncertainty falls in, 0 to {@code bandCount - 1}
 * @param uncertaintyBandCount how many bands the scale has, positive
 */
public record ScanProgressProjection(
        ContactToken contact,
        ScanTier tier,
        ScanTier deepestReachable,
        int progressPermille,
        int uncertaintyBand,
        int uncertaintyBandCount) {

    /** The band count this issue ships: tight, close, loose, wide, and vague. */
    public static final int DEFAULT_UNCERTAINTY_BANDS = 5;

    public ScanProgressProjection {
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(deepestReachable, "deepestReachable");
        if (progressPermille < 0 || progressPermille > 1000) {
            throw new IllegalArgumentException(
                    "progress must be 0..1000 permille, got " + progressPermille);
        }
        if (uncertaintyBandCount < 1) {
            throw new IllegalArgumentException(
                    "band count must be positive, got " + uncertaintyBandCount);
        }
        if (uncertaintyBand < 0 || uncertaintyBand >= uncertaintyBandCount) {
            throw new IllegalArgumentException(
                    "band " + uncertaintyBand + " is outside 0.." + (uncertaintyBandCount - 1));
        }
    }

    /**
     * Which uncertainty band a tier and confidence fall in.
     *
     * <p>A pure function of two already-disclosed quantities, and deliberately nothing else. Band
     * zero is the tightest plot. Depth narrows the band because a deeper scan produces a better
     * fix; confidence narrows it because a fresher reading has drifted less.
     *
     * @param tier the depth held
     * @param confidence how far the belief may have drifted
     * @param bandCount how many bands the scale has, positive
     * @return the band index
     */
    public static int uncertaintyBandOf(ScanTier tier, Confidence confidence, int bandCount) {
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(confidence, "confidence");
        if (bandCount < 1) {
            throw new IllegalArgumentException("band count must be positive, got " + bandCount);
        }
        int depth = switch (tier) {
            case NONE -> 0;
            case BASIC -> 250;
            case BETTER -> 600;
            case DEEP -> 1000;
        };
        // Depth and confidence weigh equally: a stale analysis and a fresh classification land in
        // neighbouring bands, which is the honest reading of both.
        int certainty = (depth + confidence.permille()) / 2;
        int band = (1000 - certainty) * bandCount / 1001;
        return Math.max(0, Math.min(bandCount - 1, band));
    }
}
