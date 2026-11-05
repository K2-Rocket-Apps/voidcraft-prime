package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.domain.projectile.NullstarContactHook;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.NullstarCorridor;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarTuning;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Spends a Nullstar's locked budget at contact (ADR-0151, design §9–§10.1).
 *
 * <p>Ship contact: the punch share goes as {@code punchPulses} RAY requests, one per tick, down a
 * lateral corridor along the round's velocity; then the pool (radial share plus every pulse's
 * {@code leftoverExit}) goes as BLAST splash pulses on the struck ship, one per tick, until the pool
 * is empty, the grade's pulse cap is reached, two consecutive pulses spend under
 * {@link NullstarTuning#SPLASH_STALL_PERMILLE}, or the ship is gone. What remains is handed to the
 * terrain wave. Ground contact hands the whole budget to the wave at once.
 *
 * <p>This system never subtracts shield, field, armour or crew itself: every such spend is the
 * {@code DamageEngine}'s, reported back through {@link DamageOutcomeObserver} and booked into the
 * detonation's {@link NullstarLedger} so that {@code pool + inFlight + buckets == budget} holds
 * after every tick.
 *
 * <p>{@link #tick} runs in P7 after projectiles advance and before the damage engine resolves.
 */
@CalledOn(ThreadRole.GAME)
public final class NullstarDetonationSystem implements NullstarContactHook, DamageOutcomeObserver {

    static final String CAUSE_PREFIX = "nullstar:";
    /** Same least-biased placeholder {@code ProjectileSystem} submits for every warhead. */
    static final int NEUTRAL_FREQUENCY_DECI_GHZ =
            (ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) / 2;
    private static final int CLOSED_LEDGERS_KEPT = 256;
    private static final WorldVector DOWN = new WorldVector(0, -1, 0);

    private final NullstarDamagePort damage;
    private final int maxBlastRadiusCells;
    private final Map<String, NullstarDetonation> active = new LinkedHashMap<>();
    private final Map<ProjectileKey, NullstarLedger> closed = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ProjectileKey, NullstarLedger> eldest) {
            return size() > CLOSED_LEDGERS_KEPT;
        }
    };
    private Optional<NullstarWaveRequest.Sink> waves = Optional.empty();
    private Optional<NullstarDetonateEvent.Listener> detonations = Optional.empty();
    private long ledgerFaults;
    private long listenerFailures;

    /**
     * @param damage the damage engine port
     * @param maxBlastRadiusCells the engine's {@code DamageConfig.maxBlastRadiusCells()}
     */
    public NullstarDetonationSystem(NullstarDamagePort damage, int maxBlastRadiusCells) {
        this.damage = Objects.requireNonNull(damage, "damage");
        if (maxBlastRadiusCells < 1 || maxBlastRadiusCells > DamageConfig.RADIUS_CEILING) {
            throw new IllegalArgumentException("max blast radius outside 1.." + DamageConfig.RADIUS_CEILING);
        }
        this.maxBlastRadiusCells = maxBlastRadiusCells;
    }

    /** Installs the terrain-wave scheduler (Task 6). Without one the hand-off pool is booked unloaded. */
    public void useWaves(NullstarWaveRequest.Sink sink) {
        this.waves = Optional.of(Objects.requireNonNull(sink, "sink"));
    }

    /** Installs the presentation listener for detonation packets. */
    public void useDetonationListener(NullstarDetonateEvent.Listener listener) {
        this.detonations = Optional.of(Objects.requireNonNull(listener, "listener"));
    }

    @Override
    public void onContact(
            ProjectileKey key, ComponentGrade grade, int budget, DimensionKey dimension, WorldPoint impact,
            WorldVector velocity, Optional<ShipHandle> struck, Optional<DamageProvenance> provenance,
            TickStamp tick) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(struck, "struck");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(tick, "tick");
        String cause = CAUSE_PREFIX + key;
        if (active.containsKey(cause) || closed.containsKey(key)) {
            return; // a round detonates once
        }
        int locked = Math.max(0, Math.min(budget, NullstarTuning.of(grade).budget()));
        // Design §9: the corridor axis is the final velocity; below 0.1 m/tick it would be the
        // muzzle→impact line, which the hook does not carry, so a near-stationary round punches down.
        WorldVector forward = velocity.length() >= 0.1 ? velocity.scaled(1.0 / velocity.length()) : DOWN;
        NullstarDetonation d = new NullstarDetonation(
                key, grade, locked, dimension, impact, forward, struck, provenance);
        active.put(cause, d);
        notifyDetonate(new NullstarDetonateEvent(key, grade, dimension, impact, forward, tick));
        if (struck.isEmpty()) {
            emitWave(d, impact, tick);
        }
    }

    /** One P7 step for every live detonation: at most one pulse each. */
    public void tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        Iterator<NullstarDetonation> it = active.values().iterator();
        List<NullstarDetonation> done = new ArrayList<>();
        while (it.hasNext()) {
            NullstarDetonation d = it.next();
            try {
                switch (d.phase) {
                    case PUNCH -> stepPunch(d, now);
                    case SPLASH -> stepSplash(d, now);
                    case CLOSING -> {
                        if (!d.waveDone && now.tick() >= d.waveDeadline) {
                            d.waveDone = true; // the wave sink never reported: close anyway
                        }
                        if (d.waveDone && now.tick() >= d.closeAtTick) {
                            done.add(d);
                        }
                    }
                }
            } catch (RuntimeException fault) {
                // Never throw into the P7 tick loop: count it and force this detonation closed.
                countFault();
                d.phase = NullstarDetonation.Phase.CLOSING;
                d.closeAtTick = now.tick();
                d.forced = true;
                if (!done.contains(d)) {
                    done.add(d);
                }
            }
        }
        for (NullstarDetonation d : done) {
            // Unanswered pulses: Ledger.close books in-flight as DISSIPATED_LATE (never silently dropped).
            guard(d.ledger::close);
            if (d.forced) {
                guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_REFUSED));
            } else if (waves.isEmpty()) {
                guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_UNLOADED));
            } else if (reportingSink()) {
                // Leftover of outcomes that came back after the wave ended: nobody will spend it.
                guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_LATE));
            }
            d.pending.clear();
            active.remove(d.causeRef());
            closed.put(d.key, d.ledger);
        }
        waves.ifPresent(sink -> {
            try {
                sink.tick(now);
            } catch (RuntimeException failed) {
                countListenerFailure();
            }
        });
    }

    /**
     * A reporting wave sink finished spending {@code key}'s pool; the books close after
     * {@link NullstarTuning#LEDGER_CLOSE_GRACE_TICKS}.
     */
    public void waveEnded(ProjectileKey key, TickStamp now) {
        NullstarDetonation d = active.get(CAUSE_PREFIX + Objects.requireNonNull(key, "key"));
        if (d == null || d.phase != NullstarDetonation.Phase.CLOSING) {
            return;
        }
        d.waveDone = true;
        d.closeAtTick = now.tick() + NullstarTuning.LEDGER_CLOSE_GRACE_TICKS;
        if (d.ledger.pool() > 0) {
            guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_LATE));
        }
    }

    /**
     * One BLAST splash pulse on a ship the terrain wave reached (design A10.2), spent from the
     * detonation's pool and booked like every other pulse.
     *
     * @param key the round
     * @param ship the ship the wave touched
     * @param cell the first of its cells the wave reached
     * @param eu energy, at most the pool
     * @return true when the pulse is in flight
     */
    public boolean submitSplash(ProjectileKey key, ShipHandle ship, BlockCell cell, int eu) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        NullstarDetonation d = active.get(CAUSE_PREFIX + Objects.requireNonNull(key, "key"));
        if (d == null || d.phase != NullstarDetonation.Phase.CLOSING || d.waveDone || eu <= 0
                || eu > d.ledger.pool()) {
            return false;
        }
        Optional<Long> frame = damage.boundFrameVersion(ship);
        if (frame.isEmpty()) {
            return false;
        }
        WorldPoint centre = new WorldPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
        int radius = Math.max(1, Math.min(
                d.tuning.splashRadius(Integer.MAX_VALUE), maxBlastRadiusCells));
        int before = d.pending.size();
        submit(d, ship, frame.orElseThrow(), centre, centre.plus(d.forward.scaled(-2.0)), eu, DamageKind.BLAST,
                radius, 0, Optional.of(centre));
        return d.pending.size() > before;
    }

    private boolean reportingSink() {
        return waves.map(NullstarWaveRequest.Sink::reportsEnd).orElse(false);
    }

    /** @return the detonation's ledger, live or recently closed */
    public Optional<NullstarLedger> ledger(ProjectileKey key) {
        NullstarDetonation d = active.get(CAUSE_PREFIX + key);
        return d != null ? Optional.of(d.ledger) : Optional.ofNullable(closed.get(key));
    }

    /** @return detonations still being spent or awaiting close */
    public int activeDetonations() {
        return active.size();
    }

    /** @return how many ledger mutations or detonation steps faulted and were counted */
    public long ledgerFaults() {
        return ledgerFaults;
    }

    /** @return how many wave or detonate listener calls threw */
    public long listenerFailures() {
        return listenerFailures;
    }

    @Override
    public void onDamageOutcome(DamageOutcome outcome) {
        DamageRequest request = outcome.queued().request();
        onOutcome(request.causeRef(), request.sequence(), outcome.plan().map(p -> p.energy()));
    }

    /**
     * Books one ended request. Package-private so tests feed accounts without building plans.
     *
     * @param committed the plan's account, empty when the engine refused it
     */
    void onOutcome(String causeRef, long sequence, Optional<EnergyAccount> committed) {
        if (causeRef == null || !causeRef.startsWith(CAUSE_PREFIX)) {
            return;
        }
        NullstarDetonation d = active.get(causeRef);
        if (d == null) {
            return;
        }
        NullstarDetonation.Pending p = d.pending.remove(sequence);
        if (p == null) {
            return;
        }
        if (committed.isEmpty()) {
            guard(() -> d.ledger.refuse(p.energy()));
            return;
        }
        EnergyAccount acct = committed.orElseThrow();
        guard(() -> d.ledger.settle(acct, p.volume()));
        if (d.phase == NullstarDetonation.Phase.CLOSING && d.waveDone && reportingSink()) {
            // Late leftover after the wave ended: book it, never back to an orphan pool.
            guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_LATE));
        }
        if (d.phase == NullstarDetonation.Phase.CLOSING && waves.isEmpty()) {
            // Late leftover after the no-sink hand-off: book it with the remainder, never back to an orphan pool.
            guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_UNLOADED));
        }
        if (p.volume() && d.phase == NullstarDetonation.Phase.SPLASH) {
            long spent = (long) acct.incoming() - acct.leftoverExit();
            boolean low = spent * 1000L < (long) p.energy() * NullstarTuning.SPLASH_STALL_PERMILLE;
            d.lowSpendStreak = low ? d.lowSpendStreak + 1 : 0;
        }
    }

    private void stepPunch(NullstarDetonation d, TickStamp now) {
        ShipHandle ship = d.struck.orElseThrow();
        Optional<Long> frame = damage.boundFrameVersion(ship);
        if (frame.isEmpty()) {
            // Struck ship gone or split away (design §12): no hull claims the line any more, so the
            // unfired pulses stay in the pool and join the radial hand-off.
            emitWave(d, d.contact, now);
            return;
        }
        int i = d.nextPulse++;
        int energy = NullstarCorridor.pulseEnergy(d.tuning, d.punch, i);
        int[] o = d.offsets.get(i);
        WorldPoint impact = d.contact.plus(d.u.scaled(o[0])).plus(d.v.scaled(o[1])).plus(d.forward.scaled(-0.5));
        WorldPoint origin = impact.plus(d.forward.scaled(-2.0));
        submit(d, ship, frame.orElseThrow(), impact, origin, energy, DamageKind.RAY, 0,
                d.tuning.punchDepthCells(), Optional.empty());
        if (d.nextPulse >= d.tuning.punchPulses()) {
            d.phase = NullstarDetonation.Phase.SPLASH;
        }
    }

    private void stepSplash(NullstarDetonation d, TickStamp now) {
        ShipHandle ship = d.struck.orElseThrow();
        WorldPoint centre = splashCentre(d);
        Optional<Long> frame = damage.boundFrameVersion(ship);
        if (frame.isEmpty() || d.ledger.pool() <= 0 || d.splashPulses >= d.tuning.maxSplashPulses()
                || d.lowSpendStreak >= 2) {
            emitWave(d, centre, now);
            return;
        }
        int j = d.splashPulses++;
        int energy = (int) Math.min(d.ledger.pool(), d.tuning.splashPulseEnergy());
        int radius = Math.max(1, Math.min(d.tuning.splashRadius(j), maxBlastRadiusCells));
        WorldPoint origin = centre.plus(d.forward.scaled(-2.0));
        submit(d, ship, frame.orElseThrow(), centre, origin, energy, DamageKind.BLAST, radius, 0,
                Optional.of(centre));
    }

    /**
     * Design §10.1 asks for the centre pulse's exit point or deepest cell. Outcomes carry no world
     * geometry, so the splash centres one cell inside the entry face along the corridor axis.
     * TODO(Task 9): centre on the centre pulse's deepest committed cell once the plan exposes it.
     */
    private static WorldPoint splashCentre(NullstarDetonation d) {
        return d.contact.plus(d.forward.scaled(1.0));
    }

    private void submit(
            NullstarDetonation d, ShipHandle ship, long frame, WorldPoint impact, WorldPoint origin, int energy,
            DamageKind kind, int radius, int travel, Optional<WorldPoint> blastCentre) {
        if (energy <= 0) {
            return;
        }
        if (!guard(() -> d.ledger.submit(energy))) {
            return; // ledger refused the spend: never send EU the books do not hold
        }
        DamageResult<?> result = null;
        long sequence;
        try {
            sequence = damage.mintRequestSequence(ship);
            DamageRequest request = new DamageRequest(
                    ship, frame, impact, origin, Optional.of(d.forward), energy, NEUTRAL_FREQUENCY_DECI_GHZ,
                    kind, DamageIngress.PRIMARY, radius, travel, d.causeRef(), sequence, d.provenance,
                    blastCentre);
            result = damage.submit(request);
        } catch (IllegalArgumentException invalid) {
            guard(() -> d.ledger.refuse(energy));
            return;
        } catch (RuntimeException failed) {
            guard(() -> d.ledger.refuse(energy));
            throw failed; // tick() counts it and force-closes this detonation
        }
        if (result == null || !result.isAvailable()) {
            guard(() -> d.ledger.refuse(energy));
            return;
        }
        d.pending.put(sequence, new NullstarDetonation.Pending(kind == DamageKind.BLAST, energy));
    }

    private void emitWave(NullstarDetonation d, WorldPoint at, TickStamp now) {
        d.phase = NullstarDetonation.Phase.CLOSING;
        d.closeAtTick = now.tick() + NullstarTuning.LEDGER_CLOSE_GRACE_TICKS;
        BlockCell origin = new BlockCell(
                (int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
        if (waves.isEmpty()) {
            guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_UNLOADED));
            return;
        }
        NullstarWaveRequest.Sink sink = waves.orElseThrow();
        boolean reporting = sink.reportsEnd();
        if (reporting) {
            d.waveDone = false;
            d.waveDeadline = now.tick() + d.tuning.maxWaveTicks() + 2L * NullstarTuning.LEDGER_CLOSE_GRACE_TICKS;
        }
        try {
            sink.accept(new NullstarWaveRequest(
                    d.key, d.grade, d.dimension, origin, d.ledger.pool(), d.ledger, d.provenance));
        } catch (RuntimeException failed) {
            countListenerFailure();
            // The wave never started: nothing will spend the pool.
            guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_REFUSED));
            d.waveDone = true;
        }
    }

    private void notifyDetonate(NullstarDetonateEvent event) {
        detonations.ifPresent(l -> {
            try {
                l.onDetonate(event);
            } catch (RuntimeException failed) {
                countListenerFailure();
            }
        });
    }

    private boolean guard(Runnable ledgerCall) {
        try {
            ledgerCall.run();
            return true;
        } catch (RuntimeException refused) {
            countFault();
            return false;
        }
    }

    private void countFault() {
        if (ledgerFaults < Long.MAX_VALUE) {
            ledgerFaults++;
        }
    }

    private void countListenerFailure() {
        if (listenerFailures < Long.MAX_VALUE) {
            listenerFailures++;
        }
    }
}
