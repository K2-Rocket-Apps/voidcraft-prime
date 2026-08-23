package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationSource;
import java.util.Objects;
import java.util.Optional;

/**
 * The most recent reason one ship's compartment mirror was marked dirty.
 *
 * <p>Retained per ship and answered by diagnostics: "why is this topology rebuilding" is the
 * question a developer asks when a room reports the wrong volume, and the answer has to name the
 * kind of edit, where it landed, when, and how many causes were coalesced into the queued job.
 *
 * @param source why the work was queued
 * @param region the ship-local region, empty for a whole-ship obligation
 * @param tick when the newest retained cause was observed
 * @param causeCount how many causes the queued job now represents
 */
public record CompartmentCause(
        InvalidationSource source,
        Optional<BlockRegion> region,
        TickStamp tick,
        long causeCount) {

    public CompartmentCause {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(tick, "tick");
        if (causeCount <= 0L) {
            throw new IllegalArgumentException("cause count must be positive, got " + causeCount);
        }
    }

    /** Whether this obligation covers the whole ship rather than one region. */
    public boolean wholeShip() {
        return region.isEmpty();
    }
}
