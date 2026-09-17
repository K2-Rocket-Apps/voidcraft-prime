package dev.voidcraft.model.ewar;

/**
 * The bounds a decoy projection lives inside.
 *
 * <p>Every field here exists because the issue's own non-goals say a spoof must be bounded, and
 * because an unbounded one is a memory-exhaustion path a player drives by pressing a button. A
 * decoy is short-lived, low-confidence, capped in number per emitter and per observer, and capped
 * in the depth it can ever be believed at.
 *
 * <p>{@code discriminationThresholdPermille} is the counter-detection policy. An observer whose own
 * suite is good enough stops accepting new projections from that emitter, and what they already
 * hold expires normally. It is a policy rather than a flag deliberately: nothing on the wire ever
 * says a contact is a decoy, because that is the answer the whole subsystem exists to withhold. A
 * good sensor operator stops being fooled; they are never told they were.
 *
 * @param lifetimeTicks how long one projection survives, positive
 * @param launchIntervalTicks the cooldown between launches from one emitter, positive
 * @param maxPerEmitter how many live projections one emitter may sustain, positive
 * @param maxPerObserver how many projections one observer may hold at once, positive
 * @param confidenceCapPermille the most confidence a projection may ever carry, 0 to 1000
 * @param offsetMetres how far from the emitting hull a decoy is projected, positive
 * @param discriminationThresholdPermille the suite quality at or above which an observer stops
 *     accepting new projections, 0 to 1000
 */
public record SpoofTuning(
        int lifetimeTicks,
        int launchIntervalTicks,
        int maxPerEmitter,
        int maxPerObserver,
        int confidenceCapPermille,
        int offsetMetres,
        int discriminationThresholdPermille) {

    /** The balance this issue ships: a decoy lives fifteen seconds and never survives a good suite. */
    public static final SpoofTuning DEFAULT = new SpoofTuning(300, 60, 3, 6, 350, 400, 800);

    public SpoofTuning {
        requirePositive(lifetimeTicks, "lifetimeTicks");
        requirePositive(launchIntervalTicks, "launchIntervalTicks");
        requirePositive(maxPerEmitter, "maxPerEmitter");
        requirePositive(maxPerObserver, "maxPerObserver");
        requirePositive(offsetMetres, "offsetMetres");
        requirePermille(confidenceCapPermille, "confidenceCapPermille");
        requirePermille(discriminationThresholdPermille, "discriminationThresholdPermille");
        if (maxPerEmitter > maxPerObserver) {
            throw new IllegalArgumentException(
                    "one emitter must not be able to fill an observer's whole decoy budget");
        }
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
