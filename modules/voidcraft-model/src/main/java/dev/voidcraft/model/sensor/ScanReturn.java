package dev.voidcraft.model.sensor;

import java.util.Objects;

/**
 * One sweep's result against one target: how deep it got and how good it was.
 *
 * <p>The signal strength travels beside the confidence even though they are numerically equal
 * today, because they answer different questions and will not stay equal. Confidence is what the
 * observer is told about how far their belief may have drifted; signal is what the server used to
 * decide which tier was earned. A later electronic-warfare effect that caps disclosed confidence
 * without changing what the suite physically received needs both to exist separately.
 *
 * @param tier the depth this return earned
 * @param confidence how far the resulting belief may have drifted
 * @param signalPermille the strength of the return itself, server-side only
 */
public record ScanReturn(ScanTier tier, Confidence confidence, int signalPermille) {

    public ScanReturn {
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(confidence, "confidence");
        if (tier == ScanTier.NONE) {
            throw new IllegalArgumentException("a return that earns nothing is not a return");
        }
        if (signalPermille < 0 || signalPermille > 1000) {
            throw new IllegalArgumentException(
                    "signal must be 0..1000 permille, got " + signalPermille);
        }
    }
}
