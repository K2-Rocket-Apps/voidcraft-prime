package dev.voidcraft.model.tractor;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * One visible tractor beam as a watching client may know it (ADR-0073): where it leaves its own
 * hull, which hull it holds and where, what it is doing, and how hard it is working, coarsely.
 *
 * <p><b>What is deliberately absent</b>, and pinned by a disclosure test on the packet that carries
 * this: no {@code ShipKey}, no emitter component, no force, torque, watts or heat, and no fault
 * code. The two hulls are named by the Valkyrien Skies ids a client already holds for every ship it
 * renders; the two points are in each hull's own model space, so the client welds each end to its
 * own ship's render transform. The strain is a band, not a number.
 *
 * @param emitter where the beam leaves its source, the emitter cell's centre in the source's model space
 * @param targetId the Valkyrien Skies id of the held hull
 * @param attachment where the beam holds, the latched cell's centre in the target's model space
 * @param mode what the beam is doing; never {@link TractorMode#RELEASE}
 * @param strainBand how hard the beam is working, {@code 0} (easy) to {@link #MAX_STRAIN_BAND} (near breaking)
 * @param phase whether it holds, broke, or was let go
 */
public record TractorBeamSample(
        ModelPoint emitter, long targetId, ModelPoint attachment, TractorMode mode, int strainBand,
        TractorBeamPhase phase) {

    /** The highest strain band: past {@link #BAND_UPPER_BOUNDS}' last bound, a beam is near breaking. */
    public static final int MAX_STRAIN_BAND = 3;

    /** The strain fractions (of a link's limit) that separate the bands, ascending. */
    private static final double[] BAND_UPPER_BOUNDS = {0.25, 0.5, 0.8};

    public TractorBeamSample {
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(attachment, "attachment");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(phase, "phase");
        if (mode == TractorMode.RELEASE) {
            throw new IllegalArgumentException("a visible beam holds, pulls or pushes; RELEASE is its end");
        }
        if (strainBand < 0 || strainBand > MAX_STRAIN_BAND) {
            throw new IllegalArgumentException("strain band must be 0.." + MAX_STRAIN_BAND + ", got " + strainBand);
        }
    }

    /**
     * The band a strain falls in.
     *
     * @param strainFraction a link's strain as a fraction of its limit; non-finite reads as the top band
     * @return {@code 0} to {@link #MAX_STRAIN_BAND}
     */
    public static int bandOf(double strainFraction) {
        if (!Double.isFinite(strainFraction)) {
            return MAX_STRAIN_BAND;
        }
        for (int band = 0; band < BAND_UPPER_BOUNDS.length; band++) {
            if (strainFraction < BAND_UPPER_BOUNDS[band]) {
                return band;
            }
        }
        return MAX_STRAIN_BAND;
    }

    /**
     * Whether two samples are the same beam: the same emitter on the same source (the caller keys by
     * source) holding the same hull. A beam that is released and re-latches elsewhere is a new beam.
     *
     * @param other another sample from the same source
     * @return true when both describe one beam
     */
    public boolean sameBeam(TractorBeamSample other) {
        Objects.requireNonNull(other, "other");
        return emitter.equals(other.emitter) && targetId == other.targetId;
    }
}
