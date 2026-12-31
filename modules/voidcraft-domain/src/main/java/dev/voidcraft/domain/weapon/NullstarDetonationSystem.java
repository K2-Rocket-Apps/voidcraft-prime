package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.domain.projectile.NullstarContactHook;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.BlastShell;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.ExplosionVolume;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.NullstarCorridor;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarTuning;
import java.util.ArrayList;
import java.util.HashMap;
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
 * {@code leftoverExit}) goes as BLAST splash pulses on the struck ship, one per tick. The splash is a ball of
 * the grade's largest splash radius about the middle of the hole the corridor punched, worked through band by
 * band ({@link ExplosionVolume#shells}): one plan samples at most the engine's {@code maxScanCellsPerHit} cells,
 * so repeating a whole-ball blast would strike the same nearest core every time and stall once it was hollow.
 * It ends when the pool is empty, every band has been walked through, the grade's pulse cap is reached or the
 * ship is gone. What remains is handed to the terrain wave. Ground contact hands the whole budget to the wave at
 * once; a ship the wave reaches is splashed the same way about the first of its cells the wave touched.
 *
 * <p>Every hit's geometry is kept in the struck ship's own space and re-projected through the engine's bound
 * frame for each pulse ({@link NullstarDamagePort#boundFrame}), so the corridor and the splash stay on a hull that
 * moves or turns during the second or more they take.
 *
 * <p>This system never subtracts shield, field, armour or crew itself: every such spend is the
 * {@code DamageEngine}'s, reported back through {@link DamageOutcomeObserver} and booked into the
 * detonation's {@link NullstarLedger} so that {@code pool + inFlight + buckets == budget} holds
 * after every tick. Every splash pulse is a PRIMARY request whose origin is outside the hull it strikes, so the
 * shield and hull field meet it exactly as they meet the corridor.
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
    /** How far either side of the contact a corridor line is searched for the shield bubble, in metres. */
    private static final double FIELD_SEARCH_METRES = 4_096.0;

    /**
     * What one ship's splash has done so far, for tests and diagnostics.
     *
     * @param ship the ship
     * @param radius the ball's radius, in cells
     * @param centre the ship-local cell the ball is centred on
     * @param bands how many bands the ball was cut into
     * @param bandsWalked how many of them pulses have walked through
     * @param pulses pulses submitted
     * @param finished whether the splash on this ship is over
     */
    public record SplashView(
            ShipKey ship, int radius, BlockCell centre, int bands, int bandsWalked, int pulses, boolean finished) {
    }

    /** What one ended pulse reported: its account, whether its plan stopped early, and the cells it changed. */
    private record Settled(EnergyAccount account, boolean truncated, List<BlockCell> cells) {
    }

    private final NullstarDamagePort damage;
    private final int maxBlastRadiusCells;
    private final int maxScanCellsPerHit;
    private final Map<Integer, List<BlastShell>> shellsByRadius = new HashMap<>();
    private final Map<String, NullstarDetonation> active = new LinkedHashMap<>();
    private final Map<ProjectileKey, NullstarLedger> closed = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ProjectileKey, NullstarLedger> eldest) {
            return size() > CLOSED_LEDGERS_KEPT;
        }
    };
    private Optional<NullstarWaveRequest.Sink> waves = Optional.empty();
    private Optional<NullstarDetonateEvent.Listener> detonations = Optional.empty();
    private ShieldFieldLookup fields = ShieldFieldLookup.none();
    private long ledgerFaults;
    private long listenerFailures;
    private long currentTick;

    /**
     * @param damage the damage engine port
     * @param maxBlastRadiusCells the engine's {@code DamageConfig.maxBlastRadiusCells()}
     */
    public NullstarDetonationSystem(NullstarDamagePort damage, int maxBlastRadiusCells) {
        this(damage, maxBlastRadiusCells, DamageConfig.defaults(DamageTier.S).maxScanCellsPerHit());
    }

    /**
     * @param damage the damage engine port
     * @param config the limits the engine resolves under: a splash band never holds more cells than one plan may
     *     sample, and no splash radius exceeds the engine's blast radius
     */
    public NullstarDetonationSystem(NullstarDamagePort damage, DamageConfig config) {
        this(damage, Objects.requireNonNull(config, "config").maxBlastRadiusCells(), config.maxScanCellsPerHit());
    }

    /**
     * @param damage the damage engine port
     * @param maxBlastRadiusCells the engine's {@code DamageConfig.maxBlastRadiusCells()}
     * @param maxScanCellsPerHit the engine's {@code DamageConfig.maxScanCellsPerHit()}
     */
    public NullstarDetonationSystem(NullstarDamagePort damage, int maxBlastRadiusCells, int maxScanCellsPerHit) {
        this.damage = Objects.requireNonNull(damage, "damage");
        if (maxBlastRadiusCells < 1 || maxBlastRadiusCells > DamageConfig.RADIUS_CEILING) {
            throw new IllegalArgumentException("max blast radius outside 1.." + DamageConfig.RADIUS_CEILING);
        }
        if (maxScanCellsPerHit < 1 || maxScanCellsPerHit > DamageConfig.SCAN_CEILING) {
            throw new IllegalArgumentException("max scan cells outside 1.." + DamageConfig.SCAN_CEILING);
        }
        this.maxBlastRadiusCells = maxBlastRadiusCells;
        this.maxScanCellsPerHit = maxScanCellsPerHit;
    }

    /** Installs the terrain-wave scheduler (Task 6). Without one the hand-off pool is booked unloaded. */
    public void useWaves(NullstarWaveRequest.Sink sink) {
        this.waves = Optional.of(Objects.requireNonNull(sink, "sink"));
    }

    /**
     * Installs the struck ships' shield fields, so every corridor line and every splash pulse starts inside the
     * bubble its line enters and comes from outside it: the engine's shield boundary then meets each of them where
     * it crossed the field. Without it a line starts half a cell before the contact, as on a hull with no field.
     */
    public void useShieldFields(ShieldFieldLookup lookup) {
        this.fields = Objects.requireNonNull(lookup, "lookup");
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
        onContact(key, grade, budget, dimension, impact, velocity, struck, provenance, tick,
                NullstarContactHook.Context.ORDINARY);
    }

    @Override
    public void onContact(
            ProjectileKey key, ComponentGrade grade, int budget, DimensionKey dimension, WorldPoint impact,
            WorldVector velocity, Optional<ShipHandle> struck, Optional<DamageProvenance> provenance,
            TickStamp tick, NullstarContactHook.Context context) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(struck, "struck");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(context, "context");
        String cause = CAUSE_PREFIX + key;
        if (active.containsKey(cause) || closed.containsKey(key)) {
            return; // a round detonates once
        }
        int locked = Math.max(0, Math.min(budget, NullstarTuning.of(grade).budget()));
        // Design §9: the corridor axis is the final velocity; below 0.1 m/tick it would be the
        // muzzle→impact line, which the hook does not carry, so a near-stationary round punches down.
        WorldVector forward = velocity.length() >= 0.1 ? velocity.scaled(1.0 / velocity.length()) : DOWN;
        // The corridor and the splash live in the struck ship's own space from here on (named conversion through
        // her bound frame): a world-fixed contact would drift off a hull that moves during the punch.
        Optional<ShipFrame> bound = struck.flatMap(this::frameOf);
        NullstarDetonation d = new NullstarDetonation(
                key, grade, locked, dimension, impact, forward, struck, provenance,
                bound.orElseGet(() -> worldFrame(dimension)));
        d.worldAnchored = struck.isPresent() && bound.isEmpty();
        d.fromInsideField = struck.isPresent() && context.fromInsideField();
        d.sparedLauncher = context.sparedLauncher();
        active.put(cause, d);
        notifyDetonate(new NullstarDetonateEvent(key, grade, dimension, impact, forward, tick));
        if (struck.isEmpty()) {
            emitWave(d, impact, tick);
        }
    }

    /** One P7 step for every live detonation: at most one pulse each per ship. */
    public void tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        currentTick = now.tick();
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
     * detonation's pool and booked like every other pulse. The first call for a ship centres its splash ball on
     * {@code cell}; later calls work through that ball band by band, one pulse at a time.
     *
     * @param key the round
     * @param ship the ship the wave touched
     * @param cell the first of its cells the wave reached (world)
     * @param eu energy, at most the pool
     * @return true while the splash on that ship goes on (a pulse is in flight); false once it is over
     */
    public boolean submitSplash(ProjectileKey key, ShipHandle ship, BlockCell cell, int eu) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        NullstarDetonation d = active.get(CAUSE_PREFIX + Objects.requireNonNull(key, "key"));
        if (d == null || d.phase != NullstarDetonation.Phase.CLOSING || d.waveDone || eu <= 0
                || eu > d.ledger.pool()) {
            return false;
        }
        Optional<Long> version = damage.boundFrameVersion(ship);
        if (version.isEmpty()) {
            return false;
        }
        ShipFrame frame = frameOf(ship).orElseGet(() -> worldFrame(d.dimension));
        NullstarDetonation.ShipSplash s = d.splashes.get(ship.ship());
        if (s == null) {
            ModelPoint centre = cellCentre(frame.toModel(
                    new WorldPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5)).containingCell());
            ModelPoint origin = frame.toModel(d.waveOrigin);
            ModelVector toward = centre.minus(origin);
            double length = toward.length();
            ModelVector incoming = length > 1.0e-9 ? toward.scaled(1.0 / length) : frame.toModel(d.forward);
            int radius = splashRadius(d);
            s = new NullstarDetonation.ShipSplash(ship, frame, centre, centre, origin, incoming, radius,
                    shells(radius));
            d.splashes.put(ship.ship(), s);
        }
        if (s.finished || s.gutted()) {
            s.finished = true;
            return false;
        }
        if (s.pending) {
            if (currentTick - s.pendingSince < NullstarTuning.SPLASH_PENDING_TICKS) {
                return true;
            }
            s.finished = true;
            return false;
        }
        return pulse(d, s, frame, version.orElseThrow(), eu);
    }

    private boolean reportingSink() {
        return waves.map(NullstarWaveRequest.Sink::reportsEnd).orElse(false);
    }

    /** @return the detonation's ledger, live or recently closed */
    public Optional<NullstarLedger> ledger(ProjectileKey key) {
        NullstarDetonation d = active.get(CAUSE_PREFIX + key);
        return d != null ? Optional.of(d.ledger) : Optional.ofNullable(closed.get(key));
    }

    /** @return every ship a live detonation is splashing, the struck one first; empty once it closed */
    public List<SplashView> splashes(ProjectileKey key) {
        NullstarDetonation d = active.get(CAUSE_PREFIX + Objects.requireNonNull(key, "key"));
        if (d == null) {
            return List.of();
        }
        List<SplashView> views = new ArrayList<>();
        for (NullstarDetonation.ShipSplash s : d.splashes.values()) {
            views.add(new SplashView(s.ship.ship(), s.radius, s.centre.containingCell(), s.shells.size(),
                    Math.min(s.shell, s.shells.size()), s.pulses, s.finished));
        }
        return List.copyOf(views);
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
        String cause = request.causeRef();
        if (cause == null || !cause.startsWith(CAUSE_PREFIX)) {
            return;
        }
        settle(cause, request.sequence(), outcome.plan().map(
                plan -> new Settled(plan.energy(), plan.truncated(), cellsOf(plan))));
    }

    /**
     * Books one ended request. Package-private so tests feed accounts without building plans.
     *
     * @param committed the plan's account, empty when the engine refused it
     */
    void onOutcome(String causeRef, long sequence, Optional<EnergyAccount> committed) {
        settle(causeRef, sequence, committed.map(acct -> new Settled(acct, false, List.of())));
    }

    /**
     * Books one ended request with what its plan reported. Package-private for tests.
     *
     * @param committed the plan's account, empty when the engine refused it
     * @param truncated whether the plan stopped at its unit ceiling or scan cap with energy left
     * @param cells the ship-local cells the plan destroyed or damaged
     */
    void onOutcome(String causeRef, long sequence, Optional<EnergyAccount> committed, boolean truncated,
            List<BlockCell> cells) {
        settle(causeRef, sequence, committed.map(acct -> new Settled(acct, truncated, List.copyOf(cells))));
    }

    private void settle(String causeRef, long sequence, Optional<Settled> committed) {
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
        if (!p.volume()) {
            d.punchPending = Math.max(0, d.punchPending - 1);
        }
        NullstarDetonation.ShipSplash splash = p.splash().map(d.splashes::get).orElse(null);
        if (splash != null) {
            splash.pending = false;
        }
        if (committed.isEmpty()) {
            guard(() -> d.ledger.refuse(p.energy()));
            if (splash != null) {
                // A refused band would be refused again: stop rather than book the pool refused pulse by pulse.
                splash.refused++;
                splash.finished = true;
            }
            return;
        }
        Settled settled = committed.orElseThrow();
        EnergyAccount acct = settled.account();
        guard(() -> d.ledger.settle(acct, p.volume()));
        if (d.phase == NullstarDetonation.Phase.CLOSING && d.waveDone && reportingSink()) {
            // Late leftover after the wave ended: book it, never back to an orphan pool.
            guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_LATE));
        }
        if (d.phase == NullstarDetonation.Phase.CLOSING && waves.isEmpty()) {
            // Late leftover after the no-sink hand-off: book it with the remainder, never back to an orphan pool.
            guard(() -> d.ledger.closeRemainder(NullstarLedger.Bucket.DISSIPATED_UNLOADED));
        }
        if (!p.volume()) {
            recordSpan(d, settled.cells());
        }
        if (splash != null) {
            long spent = (long) acct.incoming() - acct.leftoverExit();
            // A band is walked through when the plan visited every one of its cells and still had energy left. A
            // pulse that ran dry, that the shield or field took, or that stopped at the plan's unit ceiling leaves
            // the band for the next pulse. A pulse that found nothing to spend on has nothing more to find there.
            boolean walkedThrough = !settled.truncated() && acct.leftoverExit() > 0;
            if (walkedThrough || spent == 0L) {
                splash.shell++;
            }
        }
    }

    private void stepPunch(NullstarDetonation d, TickStamp now) {
        ShipHandle ship = d.struck.orElseThrow();
        Optional<Long> version = damage.boundFrameVersion(ship);
        if (version.isEmpty()) {
            // Struck ship gone or split away (design §12): no hull claims the line any more, so the
            // unfired pulses stay in the pool and join the radial hand-off.
            emitWave(d, d.contact, now);
            return;
        }
        ShipFrame frame = placement(d, ship);
        int i = d.nextPulse++;
        int energy = NullstarCorridor.pulseEnergy(d.tuning, d.punch, i);
        int[] o = d.offsets.get(i);
        ModelPoint line = d.contactLocal.plus(d.uLocal.scaled(o[0])).plus(d.vLocal.scaled(o[1]));
        double[] along = lineThroughField(d, ship, line, d.forwardLocal, -0.5, -2.5);
        ModelPoint impact = line.plus(d.forwardLocal.scaled(along[0]));
        ModelPoint origin = line.plus(d.forwardLocal.scaled(along[1]));
        if (submit(d, ship, version.orElseThrow(), frame.toWorld(impact), frame.toWorld(origin),
                frame.toWorld(d.forwardLocal), energy, DamageKind.RAY, 0, d.tuning.punchDepthCells(),
                Optional.empty(), Optional.empty(), new NullstarDetonation.Pending(false, energy))) {
            d.punchPending++;
        }
        if (d.nextPulse >= d.tuning.punchPulses()) {
            d.phase = NullstarDetonation.Phase.SPLASH;
            d.punchEndedAt = now.tick();
        }
    }

    private void stepSplash(NullstarDetonation d, TickStamp now) {
        ShipHandle ship = d.struck.orElseThrow();
        NullstarDetonation.ShipSplash s = d.splashes.get(ship.ship());
        Optional<Long> version = damage.boundFrameVersion(ship);
        if (version.isEmpty()) {
            emitWave(d, s == null ? d.contact : s.anchor.toWorld(s.centre), now);
            return;
        }
        ShipFrame frame = placement(d, ship);
        if (s == null) {
            if (d.punchPending > 0 && now.tick() - d.punchEndedAt < NullstarTuning.PUNCH_SETTLE_TICKS) {
                return; // the centre is chosen from the corridor's committed cells: wait for its last outcomes
            }
            s = struckSplash(d, frame);
            d.splashes.put(ship.ship(), s);
        }
        if (s.pending) {
            if (now.tick() - s.pendingSince < NullstarTuning.SPLASH_PENDING_TICKS) {
                return; // the outcome decides whether the next pulse takes the same band or the next
            }
            s.finished = true; // stop waiting; its outcome still settles into the pool the wave reads live
        }
        if (s.finished || s.gutted() || d.ledger.pool() <= 0 || s.pulses >= d.tuning.maxSplashPulses()) {
            s.finished = true;
            emitWave(d, frame.toWorld(s.centre), now);
            return;
        }
        int energy = (int) Math.min(d.ledger.pool(), d.tuning.splashPulseEnergy());
        pulse(d, s, frame, version.orElseThrow(), energy);
    }

    /**
     * The struck ship's splash. Design §10.1 centres it on the corridor's deepest cell or exit; that puts half the
     * ball outside any hull the corridor crossed, so it is centred instead on the middle of the span the corridor
     * actually struck (first to deepest committed cell along the axis). Each pulse travels from outside the contact
     * ({@code origin}, two and a half cells back along the axis) to the first cell the corridor struck
     * ({@code entry}): the shield boundary and the hull field are tested on that path, where the corridor met them,
     * and never from a point that is already inside the ship's field.
     */
    private NullstarDetonation.ShipSplash struckSplash(NullstarDetonation d, ShipFrame frame) {
        boolean struck = d.spanFar >= d.spanNear;
        double along = struck ? (d.spanNear + d.spanFar) / 2.0 : 1.0;
        ModelPoint centre = cellCentre(d.contactLocal.plus(d.forwardLocal.scaled(along)).containingCell());
        ModelPoint entry = d.contactLocal.plus(d.forwardLocal.scaled(struck ? Math.max(0.0, d.spanNear) : 1.0));
        ModelPoint origin = d.contactLocal.plus(d.forwardLocal.scaled(
                lineThroughField(d, d.struck.orElseThrow(), d.contactLocal, d.forwardLocal, -0.5, -2.5)[1]));
        int radius = splashRadius(d);
        return new NullstarDetonation.ShipSplash(d.struck.orElseThrow(), frame, centre, entry, origin,
                d.forwardLocal, radius, shells(radius));
    }

    /** Submits one pulse over the splash's current band. */
    private boolean pulse(
            NullstarDetonation d, NullstarDetonation.ShipSplash s, ShipFrame frame, long version, int energy) {
        BlastShell band = s.shells.get(s.shell);
        boolean submitted = submit(d, s.ship, version, frame.toWorld(s.entry), frame.toWorld(s.origin),
                frame.toWorld(s.incoming), energy, DamageKind.BLAST, s.radius, 0,
                Optional.of(frame.toWorld(s.centre)), Optional.of(band),
                new NullstarDetonation.Pending(true, energy, Optional.of(s.ship.ship())));
        if (submitted) {
            s.pending = true;
            s.pendingSince = currentTick;
            s.pulses++;
        } else {
            s.refused++;
            s.finished = true;
        }
        return submitted;
    }

    /**
     * Where a corridor line starts its walk and where its pulse comes from, as distances along the axis from a point
     * on the contact plane. By default the walk starts {@code start} metres along it (half a cell before the contact,
     * so a hull face there is not skipped) and the pulse comes from {@code origin}. When the ship carries a shield
     * field and the line enters its bubble, the walk starts no earlier than half a metre inside the bubble and the
     * pulse comes from at least a metre outside it. The projectile's own strike point is only half a metre inside
     * the bubble, so a line offset sideways on a curved bubble would otherwise start outside it, and the engine's
     * boundary, finding no crossing, would let a fully charged face be bypassed.
     *
     * <p>A round that reached her hull from inside her bubble never met the field, so its lines keep their
     * default start and origin, both inside the bubble on the round's own path, and the shield boundary lets
     * them through to the hull (ADR-0064 Amendment 3).
     */
    private double[] lineThroughField(NullstarDetonation d,
            ShipHandle ship, ModelPoint line, ModelVector forward, double start, double origin) {
        Optional<ShieldFieldLookup.Field> field = fields.fieldOf(ship.ship());
        if (field.isEmpty() || d.fromInsideField) {
            return new double[] {start, origin};
        }
        ModelPoint from = line.plus(forward.scaled(-FIELD_SEARCH_METRES));
        ModelPoint to = line.plus(forward.scaled(FIELD_SEARCH_METRES));
        Optional<double[]> span = ShieldBubbleShape.around(field.orElseThrow().geometry()).segmentSpan(from, to);
        if (span.isEmpty()) {
            return new double[] {start, origin};
        }
        double entry = -FIELD_SEARCH_METRES + span.orElseThrow()[0] * 2.0 * FIELD_SEARCH_METRES;
        double walk = Math.max(start, entry + 0.5);
        return new double[] {walk, Math.min(origin, Math.min(walk - 2.0, entry - 1.0))};
    }

    private int splashRadius(NullstarDetonation d) {
        return Math.max(1, Math.min(d.tuning.splashRadius(Integer.MAX_VALUE), maxBlastRadiusCells));
    }

    private List<BlastShell> shells(int radius) {
        return shellsByRadius.computeIfAbsent(radius, r -> ExplosionVolume.shells(r, maxScanCellsPerHit));
    }

    private static void recordSpan(NullstarDetonation d, List<BlockCell> cells) {
        for (BlockCell cell : cells) {
            double along = cellCentre(cell).minus(d.contactLocal).dot(d.forwardLocal);
            d.spanNear = Math.min(d.spanNear, along);
            d.spanFar = Math.max(d.spanFar, along);
        }
    }

    private static List<BlockCell> cellsOf(DamagePlan plan) {
        List<BlockCell> cells = new ArrayList<>(plan.mutations().size() + plan.integrityChanges().size());
        for (BlockMutation mutation : plan.mutations()) {
            cells.add(mutation instanceof BlockMutation.RemoveBlock remove
                    ? remove.cell() : ((BlockMutation.SetBlock) mutation).cell());
        }
        for (BlockIntegrityChange change : plan.integrityChanges()) {
            cells.add(change.cell());
        }
        return cells;
    }

    /**
     * The struck ship's frame this tick. A detonation that met her before she was bound holds its geometry in world
     * space; the first frame she is given re-expresses it in her own space, before any pulse has been placed.
     */
    private ShipFrame placement(NullstarDetonation d, ShipHandle ship) {
        Optional<ShipFrame> frame = frameOf(ship);
        if (d.worldAnchored) {
            if (frame.isPresent() && d.nextPulse == 0 && d.splashes.isEmpty()) {
                d.anchorTo(frame.orElseThrow());
                d.worldAnchored = false;
            }
            return d.anchor;
        }
        return frame.orElse(d.anchor);
    }

    private Optional<ShipFrame> frameOf(ShipHandle ship) {
        return damage.boundFrame(ship);
    }

    /** A frame whose ship-local space is the world's own: used where no ship frame is known. */
    private static ShipFrame worldFrame(DimensionKey dimension) {
        return new ShipFrame(dimension, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
    }

    private static ModelPoint cellCentre(BlockCell cell) {
        return new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }

    private boolean submit(
            NullstarDetonation d, ShipHandle ship, long frame, WorldPoint impact, WorldPoint origin,
            WorldVector incoming, int energy, DamageKind kind, int radius, int travel,
            Optional<WorldPoint> blastCentre, Optional<BlastShell> shell, NullstarDetonation.Pending pending) {
        if (energy <= 0) {
            return false;
        }
        if (!guard(() -> d.ledger.submit(energy))) {
            return false; // ledger refused the spend: never send EU the books do not hold
        }
        DamageResult<?> result = null;
        long sequence;
        try {
            sequence = damage.mintRequestSequence(ship);
            DamageRequest request = new DamageRequest(
                    ship, frame, impact, origin, Optional.of(incoming), energy, NEUTRAL_FREQUENCY_DECI_GHZ,
                    kind, DamageIngress.PRIMARY, radius, travel, d.causeRef(), sequence, d.provenance,
                    blastCentre, shell, ShieldHitSource.NULLSTAR);
            result = damage.submit(request);
        } catch (IllegalArgumentException invalid) {
            guard(() -> d.ledger.refuse(energy));
            return false;
        } catch (RuntimeException failed) {
            guard(() -> d.ledger.refuse(energy));
            throw failed; // tick() counts it and force-closes this detonation
        }
        if (result == null || !result.isAvailable()) {
            guard(() -> d.ledger.refuse(energy));
            return false;
        }
        d.pending.put(sequence, pending);
        return true;
    }

    private void emitWave(NullstarDetonation d, WorldPoint at, TickStamp now) {
        d.phase = NullstarDetonation.Phase.CLOSING;
        d.closeAtTick = now.tick() + NullstarTuning.LEDGER_CLOSE_GRACE_TICKS;
        d.waveOrigin = at;
        d.struck.map(ship -> d.splashes.get(ship.ship())).ifPresent(s -> s.finished = true);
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
            // A wave that starts inside the struck ship after her splash travels on through her structure: her own
            // cells would otherwise wall it in at its first cell and book the whole remainder to vacuum.
            Optional<ShipKey> conduit = d.struck.map(ShipHandle::ship)
                    .filter(ship -> damage.boundFrameVersion(d.struck.orElseThrow()).isPresent());
            sink.accept(new NullstarWaveRequest(
                    d.key, d.grade, d.dimension, origin, d.ledger.pool(), d.ledger, d.provenance, conduit,
                    d.sparedLauncher));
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
