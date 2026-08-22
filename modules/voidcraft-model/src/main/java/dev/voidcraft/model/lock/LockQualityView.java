package dev.voidcraft.model.lock;

import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One observer's authoritative knowledge of one target's lock quality this tick.
 *
 * @param target the designated target
 * @param quality the current lock quality
 * @param asOf the tick this view was produced for
 */
public record LockQualityView(TargetRef target, LockQuality quality, TickStamp asOf) {
    public LockQualityView {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(quality, "quality");
        Objects.requireNonNull(asOf, "asOf");
    }
}
