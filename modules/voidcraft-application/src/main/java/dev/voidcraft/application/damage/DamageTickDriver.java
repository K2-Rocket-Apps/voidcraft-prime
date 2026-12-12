package dev.voidcraft.application.damage;

import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Optional;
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

    /**
     * The P3 frame version this driver's damage engine bound for a live ship.
     *
     * <p>A caller must use this value rather than parallel shield state when constructing an
     * authoritative request, so a request cannot accidentally name a frame that an intervening
     * lifecycle change already retired.
     *
     * @param ship the live ship incarnation
     * @return the exact bound version, empty until the driver's current tick has started
     */
    public Optional<Long> boundFrameVersion(ShipHandle ship) {
        return engine.boundFrameVersion(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Mints the durable sequence for a fresh server-authored primary interaction.
     *
     * <p>World-originating paths such as vanilla explosions have no station or weapon-system
     * producer to own this sequence. They still enter the same replay-fenced queue, so the
     * application boundary exposes the engine's mint rather than asking an adapter to invent one.
     *
     * @param ship the target incarnation
     * @return the next accepted request sequence for that ship
     */
    public long mintRequestSequence(ShipHandle ship) {
        return engine.mintRequestSequence(Objects.requireNonNull(ship, "ship"));
    }

    /** Authoritative ingress for the weapon interaction phase without exposing the engine. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public DamageResult<QueuedDamage> submit(DamageOrigin origin, DamageRequest request) {
        return engine.submit(
                Objects.requireNonNull(origin, "origin"),
                Objects.requireNonNull(request, "request"));
    }

    /** Authoritative collision ingress for the caller-owned P7/P8 slice. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public DamageResult<DamagePlan> admitContact(ContactDamageRequest request) {
        return engine.admitContact(DamageOrigin.SERVER, request);
    }

    @CalledIn(TickPhase.P8_COMMIT)
    public DamageResult<DamageCommit> commitContact(DamagePlan plan) {
        return engine.commitContact(DamageOrigin.SERVER, plan);
    }

    /** Issue #668 (C1): what a commit of a staged contact plan would answer, without committing it. */
    @CalledIn(TickPhase.P8_COMMIT)
    public java.util.Optional<dev.voidcraft.model.damage.DamageFault> preflightContact(DamagePlan plan) {
        return engine.preflightContact(plan);
    }

    /** Issue #668 (C1): drop a staged contact plan the coordinator will not commit. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void abandonContact(DamagePlan plan) {
        engine.abandonContact(plan);
    }

    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P6_SOLVE_SYSTEMS})
    public void begin(TickStamp tick) {
        engine.beginTick(Objects.requireNonNull(tick, "tick"));
    }

    /** Refreshes admission frames for vanilla contacts while the simulation clock skips a tick. */
    public void refreshExternalFrames() {
        engine.refreshExternalFrames();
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
