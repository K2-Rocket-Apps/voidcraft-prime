package dev.voidcraft.model.telemetry;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/** One immutable causal fact, ordered per ship and bounded by the journal that owns it. */
public record CausalEntry(
        ShipKey ship,
        TickStamp tick,
        long sequence,
        OptionalLong parentSequence,
        CausalKind kind,
        String causeRef,
        InvalidationTopic system,
        Optional<BlockRegion> region,
        Optional<ComponentKey> component,
        long versionBefore,
        long versionAfter,
        CausalOutcome outcome,
        Set<CausalConsumer> consumers,
        CausalSeverity severity) {

    public CausalEntry {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(parentSequence, "parentSequence");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(causeRef, "causeRef");
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(consumers, "consumers");
        Objects.requireNonNull(severity, "severity");
        consumers = Set.copyOf(consumers);
        if (sequence <= 0L) {
            throw new IllegalArgumentException("causal sequence must be positive, got " + sequence);
        }
        if (parentSequence.isPresent()
                && (parentSequence.getAsLong() <= 0L || parentSequence.getAsLong() >= sequence)) {
            throw new IllegalArgumentException("parent sequence must be positive and precede the entry");
        }
        if (causeRef.isBlank() || causeRef.length() > 256) {
            throw new IllegalArgumentException("cause reference must contain 1..256 characters");
        }
        if (versionBefore < 0L || versionAfter < 0L) {
            throw new IllegalArgumentException("causal versions must not be negative");
        }
        if (consumers.isEmpty()) {
            throw new IllegalArgumentException("a causal entry must name at least one consumer");
        }
    }

    /** Whether dropping this entry from the current-tick delivery list requires observer resync. */
    public boolean clientFacing() {
        return consumers.contains(CausalConsumer.PRESENTATION)
                || consumers.contains(CausalConsumer.TASK)
                || consumers.contains(CausalConsumer.ALERT);
    }
}
