package dev.voidcraft.diagnostics.damage;

import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.model.damage.DamageTrace;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;
import java.util.Objects;

/** Aggregate-only production diagnostics for durable queue state and complete stage traces. */
@CalledOn(ThreadRole.GAME)
public final class DamageEngineInspector {

    public static final int MAX_TRACES = 16;

    private final DamageEngine engine;

    public DamageEngineInspector(DamageEngine engine) {
        this.engine = Objects.requireNonNull(engine, "engine");
    }

    public Inspection inspect(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<DamageTrace> all = engine.traces(ship);
        int from = Math.max(0, all.size() - MAX_TRACES);
        return new Inspection(
                ship,
                engine.state().queuedCount(ship),
                engine.state().queuedTotal(),
                engine.feedbackFailureCount(),
                engine.pipeline(ship).isPresent(),
                all.subList(from, all.size()));
    }

    /** No cell, component, or hidden topology details cross this diagnostic boundary. */
    public record Inspection(
            ShipKey ship,
            int queuedForShip,
            int queuedServer,
            long feedbackFailures,
            boolean active,
            List<DamageTrace> recentTraces) {

        public Inspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(recentTraces, "recentTraces");
            recentTraces = List.copyOf(recentTraces);
            if (queuedForShip < 0 || queuedServer < queuedForShip || feedbackFailures < 0L
                    || recentTraces.size() > MAX_TRACES) {
                throw new IllegalArgumentException("damage inspection exceeds its bounds");
            }
        }
    }
}
