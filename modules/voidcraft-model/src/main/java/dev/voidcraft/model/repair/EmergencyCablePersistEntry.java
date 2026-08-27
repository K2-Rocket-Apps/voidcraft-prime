package dev.voidcraft.model.repair;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/** One temporary cable's physical cell and remaining server-tick lifetime. */
public record EmergencyCablePersistEntry(BlockCell cell, long remainingTicks) {

    public EmergencyCablePersistEntry {
        Objects.requireNonNull(cell, "cell");
        if (remainingTicks <= 0L) {
            throw new IllegalArgumentException("emergency cable remaining ticks must be positive");
        }
    }
}
