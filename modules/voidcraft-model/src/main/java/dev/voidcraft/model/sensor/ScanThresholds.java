package dev.voidcraft.model.sensor;

/**
 * How strong a return has to be, and how long it has to be held, to earn each tier.
 *
 * <p>Separating the floors from {@link ScanProgression} is what makes "how hard is it to get a
 * deep scan" a server setting rather than a code change. The default below is the balance this
 * issue ships; a server that wants analysis to be rarer raises {@link #deepFloorPermille} without
 * touching the scanner.
 *
 * <p>{@link #basicFloorPermille} is the detection floor, and it is deliberately not zero. A return
 * arbitrarily close to nothing would make range a formality: every ship inside the envelope would
 * be a contact, and a weak sensor would differ from a strong one only in how confident it was
 * about the same set.
 *
 * @param basicFloorPermille the signal below which nothing is detected at all, 1 to 1000
 * @param betterFloorPermille the signal a classification needs, at least the basic floor
 * @param deepFloorPermille the signal an analysis needs, at least the classification floor
 * @param betterHoldTicks how long a contact must be held before it can be classified, non-negative
 * @param edgeAspectPermille the fraction of a boresight return that survives at the arc's edge
 * @param emissionGainPermille how much a maximally loud target adds to a return, non-negative
 */
public record ScanThresholds(
        int basicFloorPermille,
        int betterFloorPermille,
        int deepFloorPermille,
        int betterHoldTicks,
        int edgeAspectPermille,
        int emissionGainPermille) {

    /** The balance this issue ships. */
    public static final ScanThresholds DEFAULT = new ScanThresholds(80, 350, 650, 40, 700, 500);

    public ScanThresholds {
        if (basicFloorPermille < 1 || basicFloorPermille > 1000) {
            throw new IllegalArgumentException(
                    "basic floor must be 1..1000 permille, got " + basicFloorPermille);
        }
        if (betterFloorPermille < basicFloorPermille || betterFloorPermille > 1000) {
            throw new IllegalArgumentException(
                    "better floor must be between the basic floor and 1000, got " + betterFloorPermille);
        }
        if (deepFloorPermille < betterFloorPermille || deepFloorPermille > 1000) {
            throw new IllegalArgumentException(
                    "deep floor must be between the better floor and 1000, got " + deepFloorPermille);
        }
        if (betterHoldTicks < 0) {
            throw new IllegalArgumentException(
                    "hold time must not be negative, got " + betterHoldTicks);
        }
        if (edgeAspectPermille < 0 || edgeAspectPermille > 1000) {
            throw new IllegalArgumentException(
                    "edge aspect must be 0..1000 permille, got " + edgeAspectPermille);
        }
        if (emissionGainPermille < 0) {
            throw new IllegalArgumentException(
                    "emission gain must not be negative, got " + emissionGainPermille);
        }
    }
}
