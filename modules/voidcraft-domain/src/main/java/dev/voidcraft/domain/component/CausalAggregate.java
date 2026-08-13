package dev.voidcraft.domain.component;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Objects;
import java.util.Optional;

/** A retained summary of detail entries evicted from the causal ring. */
public record CausalAggregate(
        ShipKey ship,
        CausalKind kind,
        InvalidationTopic system,
        Optional<BlockRegion> region,
        long count,
        TickStamp firstTick,
        TickStamp lastTick,
        CausalSeverity worstSeverity,
        boolean residual) {

    public CausalAggregate {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(firstTick, "firstTick");
        Objects.requireNonNull(lastTick, "lastTick");
        Objects.requireNonNull(worstSeverity, "worstSeverity");
        if (count <= 0L || lastTick.tick() < firstTick.tick()) {
            throw new IllegalArgumentException("invalid causal aggregate count or tick span");
        }
    }
}
