package dev.voidcraft.model.ewar;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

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
 * @param signalPermille how strong a return a decoy imitates, 0 to 1000. Not a confidence: the
 *     confidence and the tier a crew sees are derived from this by the same {@code ScanProgression}
 *     every real return goes through. A decoy that carried a confidence of its own would carry a
 *     number no honest contact reports, which is a one-comparison tell on the wire
 * @param offsetMetres how far from the emitting hull a decoy is projected, positive
 * @param discriminationThresholdPermille the suite quality at or above which an observer stops
 *     accepting new projections, 0 to 1000
 */
public record SpoofTuning(
        int lifetimeTicks,
        int launchIntervalTicks,
        int maxPerEmitter,
        int maxPerObserver,
        int signalPermille,
        int offsetMetres,
        int discriminationThresholdPermille) {

    /**
     * The balance this issue ships: a decoy lives fifteen seconds and never survives a good suite.
     *
     * <p>The signal is 500 permille, chosen against {@code ScanThresholds.DEFAULT}: above the
     * classification floor of 350, so a crew that holds a decoy long enough does classify it and
     * can then lock and shoot at it; below the analysis floor of 650, so it can never be analysed.
     * A decoy that could be analysed would have to report subsystems it does not have, and one that
     * could never be classified would be a contact fire control could never act on, which is a
     * decoy nobody has to answer.
     */
    public static final SpoofTuning DEFAULT = new SpoofTuning(300, 60, 3, 6, 500, 400, 800);

    public SpoofTuning {
        requirePositive(lifetimeTicks, "lifetimeTicks");
        requirePositive(launchIntervalTicks, "launchIntervalTicks");
        requirePositive(maxPerEmitter, "maxPerEmitter");
        requirePositive(maxPerObserver, "maxPerObserver");
        requirePositive(offsetMetres, "offsetMetres");
        requirePermille(signalPermille, "signalPermille");
        requirePermille(discriminationThresholdPermille, "discriminationThresholdPermille");
        if (maxPerEmitter > maxPerObserver) {
            throw new IllegalArgumentException(
                    "one emitter must not be able to fill an observer's whole decoy budget");
        }
    }

    /**
     * How often a decoy launcher of one class may launch (Issue #271). A capital launcher launches
     * twice as often — twice the decoys over an engagement — and is still held to the same
     * {@link #maxPerEmitter()} and {@link #maxPerObserver()} caps, so it saturates a plot faster
     * rather than past what the store admits. Every other class launches at {@link #launchIntervalTicks()}.
     *
     * @param grade the launcher's class
     * @return ticks between launches, at least one
     */
    public int launchIntervalTicksFor(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT, STANDARD -> launchIntervalTicks;
            case CAPITAL -> Math.max(1, launchIntervalTicks / 2);
            // ADR-0174: three and four times as often, still held to the same per-emitter and per-observer caps.
            case SUPERCAPITAL -> Math.max(1, launchIntervalTicks / 3);
            case STRATEGIC -> Math.max(1, launchIntervalTicks / 4);
        };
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
