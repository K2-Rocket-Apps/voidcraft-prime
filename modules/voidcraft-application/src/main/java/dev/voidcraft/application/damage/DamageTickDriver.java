package dev.voidcraft.application.damage;

import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.QueuedDamage;
import java.util.Objects;

/** Places production damage resolution and mutation on the authoritative tick phases. */
@CalledOn(ThreadRole.GAME)
public final class DamageTickDriver {

    private final DamageEngine engine;

    public DamageTickDriver(DamageEngine engine) {
        this.engine = Objects.requireNonNull(engine, "engine");
    }

    public DamageState state() {
        return engine.state();
    }

    /** Authoritative ingress for the weapon interaction phase without exposing the engine. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public DamageResult<QueuedDamage> submit(DamageOrigin origin, DamageRequest request) {
        return engine.submit(
                Objects.requireNonNull(origin, "origin"),
                Objects.requireNonNull(request, "request"));
    }

    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P6_SOLVE_SYSTEMS})
    public void begin(TickStamp tick) {
        engine.beginTick(Objects.requireNonNull(tick, "tick"));
    }

    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolve() {
        engine.resolveQueued();
    }

    @CalledIn(TickPhase.P8_COMMIT)
    public void commit() {
        engine.commitResolved();
    }
}
