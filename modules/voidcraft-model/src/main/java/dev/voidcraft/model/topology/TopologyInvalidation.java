package dev.voidcraft.model.topology;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * One versioned, causal obligation for downstream derived state.
 *
 * <p>A whole-ship obligation is a bounded overload representation: it retains correctness without
 * retaining an unbounded list of edit regions. Consumers still walk it in their own bounded jobs.
 *
 * @param ship affected stable ship
 * @param region affected ship-local region, empty only for a whole-ship obligation
 * @param component affected component when one is known
 * @param wholeShip whether the obligation covers the current ship extent
 * @param source why it was queued
 * @param version monotonically increasing invalidation version for the ship
 * @param topics downstream routing topics
 * @param tick tick at which the newest retained cause was observed
 * @param parentSequence causal-journal parent, when retained in detail
 * @param causeCount exact number of causes represented after coalescing
 */
public record TopologyInvalidation(
        ShipKey ship,
        Optional<BlockRegion> region,
        Optional<ComponentKey> component,
        boolean wholeShip,
        InvalidationSource source,
        long version,
        Set<InvalidationTopic> topics,
        TickStamp tick,
        OptionalLong parentSequence,
        long causeCount) {

    public TopologyInvalidation {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(topics, "topics");
        Objects.requireNonNull(tick, "tick");
        topics = Set.copyOf(topics);
        if (!wholeShip && region.isEmpty() && component.isEmpty()) {
            throw new IllegalArgumentException("a localized invalidation needs a region or component");
        }
        if (wholeShip && region.isPresent()) {
            throw new IllegalArgumentException("a whole-ship invalidation does not also carry a region");
        }
        if (version <= 0L) {
            throw new IllegalArgumentException("invalidation version must be positive, got " + version);
        }
        if (topics.isEmpty()) {
            throw new IllegalArgumentException("an invalidation must name at least one downstream topic");
        }
        if (parentSequence.isPresent() && parentSequence.getAsLong() <= 0L) {
            throw new IllegalArgumentException("parent sequence must be positive when present");
        }
        if (causeCount <= 0L) {
            throw new IllegalArgumentException("cause count must be positive, got " + causeCount);
        }
    }
}
