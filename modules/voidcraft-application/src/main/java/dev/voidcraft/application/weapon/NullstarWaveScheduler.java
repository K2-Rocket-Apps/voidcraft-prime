package dev.voidcraft.application.weapon;

import dev.voidcraft.domain.weapon.NullstarWaveRequest;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.weapon.NullstarFrontier;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarLedger.Bucket;
import dev.voidcraft.model.weapon.NullstarTuning;
import dev.voidcraft.model.weapon.TerrainProbe;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Spends a Nullstar detonation's radial pool on the world (design A10.2, ADR-0151): the terrain
 * frontier, ships the wave reaches, and crew within its radius, all metered per server tick.
 *
 * <p>Per tick, waves run round-robin (oldest first, rotating). Each wave gets the grade's
 * {@code breaksPerTick}/{@code popsPerTick}, halved per tick the server averages above
 * {@link NullstarTuning#ADAPTIVE_HALVE_MS} (floor {@link NullstarTuning#MIN_BREAKS_PER_TICK}) and
 * restored one step per tick below {@link NullstarTuning#ADAPTIVE_RESTORE_MS}, and all waves share
 * {@link NullstarTuning#GLOBAL_BREAKS_PER_TICK} breaks and {@link NullstarTuning#GLOBAL_POPS_PER_TICK}
 * probes. Every EU spent is booked into the detonation's own {@link NullstarLedger}; the pool is read
 * live each tick, so leftovers of late engine outcomes are spent too.
 *
 * <p>Runs in P7 right after {@code NullstarDetonationSystem.tick}; block breaks go through
 * {@link WorldBlockImpactPort#breakCells}, which rechecks protection.
 */
@CalledOn(ThreadRole.GAME)
public final class NullstarWaveScheduler implements NullstarWaveRequest.Sink {

    /** The largest per-wave break budget any class's tuning carries. */
    private static final int HIGHEST_BREAKS_PER_TICK = java.util.Arrays.stream(
                    dev.voidcraft.model.component.ComponentGrade.values())
            .mapToInt(grade -> NullstarTuning.of(grade).breaksPerTick()).max().orElseThrow();

    /** Most bodies one crew sweep may strike. */
    public static final int MAX_BODIES_PER_SWEEP = 16;
    /** Progress events go out every this many wave ticks. */
    public static final int PROGRESS_INTERVAL_TICKS = 2;
    /** Plan/break/confirm rounds one wave may run in one tick. */
    static final int MAX_ROUNDS_PER_TICK = 32;

    /** Hands one BLAST splash pulse on a ship the wave reached to the detonation system. */
    @FunctionalInterface
    public interface ShipSplash {
        /**
         * Submits {@code eu} from the detonation's pool as a splash pulse; the implementation moves
         * it pool → in-flight on the ledger.
         *
         * @return false when the ship is gone or the engine refused (nothing left in flight)
         */
        boolean splash(ProjectileKey key, ShipKey ship, BlockCell cell, int eu);
    }

    /** Presentation events. */
    public interface Listener {
        default void onProgress(NullstarWaveProgress progress) {
        }

        default void onEnd(NullstarWaveEnd end) {
        }
    }

    /** Told when a wave ends, so the detonation owner closes the books after its grace. */
    @FunctionalInterface
    public interface EndHook {
        void waveEnded(ProjectileKey key, TickStamp now);
    }

    @FunctionalInterface
    public interface CrewExposure {
        boolean clear(DimensionKey dimension, WorldPoint from, WorldPoint to);
    }

    private CrewExposure exposure = (dimension, from, to) -> true;

    public void useCrewExposure(CrewExposure value) {
        exposure = Objects.requireNonNull(value, "value");
    }

    private final WorldBlockImpactPort world;
    private final EntityImpactPort entities;
    private final MaterialCatalog catalog;
    private final TickHealthPort health;
    private final ShipSplash splash;
    private final Map<ProjectileKey, Wave> waves = new LinkedHashMap<>();
    /** Ended waves whose ledgers this scheduler closes itself (no end hook installed). */
    private final Map<ProjectileKey, Long> closing = new LinkedHashMap<>();
    private final Set<ProjectileKey> seen = new HashSet<>();
    private Optional<Listener> listener = Optional.empty();
    private Optional<EndHook> endHook = Optional.empty();
    private int adaptiveShift;
    private int roundRobin;
    private long faults;

    public NullstarWaveScheduler(
            WorldBlockImpactPort world, EntityImpactPort entities, MaterialCatalog catalog, TickHealthPort health,
            ShipSplash splash) {
        this.world = Objects.requireNonNull(world, "world");
        this.entities = Objects.requireNonNull(entities, "entities");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.health = Objects.requireNonNull(health, "health");
        this.splash = Objects.requireNonNull(splash, "splash");
    }

    public void useListener(Listener l) {
        this.listener = Optional.of(Objects.requireNonNull(l, "listener"));
    }

    /** Installs the ledger owner; without one this scheduler closes ended ledgers after the grace. */
    public void useEndHook(EndHook hook) {
        this.endHook = Optional.of(Objects.requireNonNull(hook, "hook"));
    }

    @Override
    public boolean reportsEnd() {
        return endHook.isPresent();
    }

    @Override
    public void accept(NullstarWaveRequest request) {
        Objects.requireNonNull(request, "request");
        if (!seen.add(request.key())) {
            return; // one wave per round
        }
        if (seen.size() > 4_096) {
            seen.clear();
            seen.add(request.key());
            seen.addAll(waves.keySet());
        }
        NullstarTuning tuning = NullstarTuning.of(request.grade());
        NullstarFrontier frontier = NullstarFrontier.start(request.origin(), tuning, catalog, request.conduit());
        waves.put(request.key(), new Wave(request, tuning, frontier));
    }

    @Override
    public void tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        adapt();
        int globalBreaks = NullstarTuning.GLOBAL_BREAKS_PER_TICK;
        int globalPops = NullstarTuning.GLOBAL_POPS_PER_TICK;
        List<Wave> order = new ArrayList<>(waves.values());
        if (!order.isEmpty()) {
            int start = Math.floorMod(roundRobin++, order.size());
            for (int i = 0; i < order.size(); i++) {
                Wave w = order.get((start + i) % order.size());
                try {
                    int[] used = step(w, now, globalBreaks, globalPops);
                    globalBreaks -= used[0];
                    globalPops -= used[1];
                } catch (RuntimeException fault) {
                    countFault();
                    end(w, Bucket.DISSIPATED_REFUSED, now);
                }
            }
        }
        closing.entrySet().removeIf(e -> {
            if (now.tick() < e.getValue()) {
                return false;
            }
            Wave w = closedLedgers.remove(e.getKey());
            if (w != null) {
                guard(w.ledger::close);
                guard(() -> w.ledger.closeRemainder(Bucket.DISSIPATED_LATE));
            }
            return true;
        });
    }

    private final Map<ProjectileKey, Wave> closedLedgers = new HashMap<>();

    /** @return waves still running */
    public int activeWaves() {
        return waves.size();
    }

    /** @return steps that threw and were force-ended */
    public long faults() {
        return faults;
    }

    /** @return the current per-wave break budget for a grade under the adaptive state */
    int breakCap(NullstarTuning tuning) {
        return Math.max(NullstarTuning.MIN_BREAKS_PER_TICK, tuning.breaksPerTick() >> adaptiveShift);
    }

    private void adapt() {
        double ms = health.averageTickMillis();
        if (ms > NullstarTuning.ADAPTIVE_HALVE_MS) {
            // Stop once even the highest class's base (strategic since ADR-0174) sits on the floor.
            if ((HIGHEST_BREAKS_PER_TICK >> (adaptiveShift + 1)) >= NullstarTuning.MIN_BREAKS_PER_TICK) {
                adaptiveShift++;
            }
        } else if (ms < NullstarTuning.ADAPTIVE_RESTORE_MS && adaptiveShift > 0) {
            adaptiveShift--;
        }
    }

    /** @return {breaks used, pops reserved} */
    private int[] step(Wave w, TickStamp now, int globalBreaks, int globalPops) {
        w.age++;
        NullstarLedger ledger = w.ledger;
        DimensionKey dim = w.request.dimension();
        Optional<DamageProvenance> prov = w.request.provenance();
        int breakCap = Math.max(0, Math.min(breakCap(w.tuning), globalBreaks));
        int popCap = Math.max(0, Math.min(
                Math.max(NullstarTuning.MIN_BREAKS_PER_TICK * 4, w.tuning.popsPerTick() >> adaptiveShift),
                globalPops));
        int brokenNow = 0;
        int[] pops = {0};
        NullstarFrontier.Step s = null;
        Map<BlockCell, BlockTypeId> solids = new HashMap<>();
        TerrainProbe base = Objects.requireNonNull(world.probe(dim), "probe");
        TerrainProbe recording = cell -> {
            pops[0]++;
            TerrainProbe.Cell c = base.probe(cell);
            if (c.kind() == TerrainProbe.Kind.SOLID) {
                solids.put(cell, c.type());
            } else if (c.kind() == TerrainProbe.Kind.UNLOADED) {
                w.sawUnloaded = true;
            }
            return c;
        };
        // Expansion waits for confirm (no tunnelling through refused breaks), so one plan only
        // reaches the current shell; replan within this tick until the caps are used.
        for (int round = 0; round < MAX_ROUNDS_PER_TICK; round++) {
            int roundBreaks = breakCap - brokenNow;
            int roundPops = popCap - pops[0];
            if (roundBreaks <= 0 || roundPops <= 0 || ledger.pool() <= 0) {
                break;
            }
            solids.clear();
            s = w.frontier.step(recording, ledger.pool(), roundBreaks, roundPops);
            w.radius = Math.max(w.radius, s.radiusReached());
            if (s.heldCount() > 0) {
                w.sawHeld = true;
            }
            for (NullstarFrontier.ShipTouch t : s.shipTouches()) {
                if (w.request.spared().filter(t.ship()::equals).isPresent()) {
                    // The launcher of a round that went off before it armed: the arming delay protects her.
                    continue;
                }
                w.ships.putIfAbsent(t.ship(), new int[] {0});
                w.shipCells.putIfAbsent(t.ship(), t.firstCell());
            }
            if (s.breaks().isEmpty()) {
                break;
            }
            WorldBlockImpactPort.BreakResult res = world.breakCells(dim, s.breaks(), prov);
            Set<BlockCell> planned = new HashSet<>(s.breaks());
            List<BlockCell> broken = new ArrayList<>();
            for (BlockCell c : res.broken()) {
                if (planned.remove(c)) {
                    broken.add(c);
                }
            }
            // Failed, unloaded or unreported cells are not charged and become held.
            List<BlockCell> notBroken = new ArrayList<>(planned);
            long cost = 0;
            for (BlockCell c : broken) {
                cost += catalog.profileOf(solids.get(c)).destroyCost();
            }
            ledger.spendFromPool(Bucket.TERRAIN, Math.min(cost, ledger.pool()));
            w.frontier.confirm(broken, notBroken);
            if (!notBroken.isEmpty()) {
                w.sawHeld = true;
            }
            brokenNow += broken.size();
            w.brokenSinceLast += broken.size();
            for (BlockCell c : broken) {
                if (w.samples.size() >= NullstarWaveProgress.MAX_SAMPLES) {
                    break;
                }
                w.samples.add(c);
            }
            if (s.exhausted()) {
                break;
            }
        }
        splashShips(w);
        // An isolated impact can exhaust the short air frontier in a single tick.
        // Give exposed crew one final sweep before the remaining pool dissipates.
        boolean scheduled = w.age % NullstarTuning.BODY_SWEEP_INTERVAL_TICKS == 0;
        if (scheduled || endReason(w, s).isPresent()) {
            sweepCrew(w, dim, prov);
        }
        if (w.age % PROGRESS_INTERVAL_TICKS == 0) {
            int sinceLast = w.brokenSinceLast;
            List<BlockCell> sampled = List.copyOf(w.samples);
            w.brokenSinceLast = 0;
            w.samples.clear();
            notify(l -> l.onProgress(new NullstarWaveProgress(w.request.key(), w.radius, sinceLast, sampled)));
        }
        Optional<Bucket> endBucket = endReason(w, s);
        endBucket.ifPresent(b -> end(w, b, now));
        return new int[] {brokenNow, pops[0]};
    }

    private Optional<Bucket> endReason(Wave w, NullstarFrontier.Step s) {
        if (splashing(w) && (w.ledger.pool() > 0 || w.ledger.inFlight() > 0)
                && w.age < w.tuning.maxWaveTicks()) {
            // A ship the wave reached is still being splashed from this pool: the terrain frontier running out
            // does not end the shockwave inside her, and its leftover must not be dissipated under her.
            return Optional.empty();
        }
        if (s != null && s.exhausted()) {
            switch (s.reason()) {
                case RADIUS -> {
                    return Optional.of(Bucket.DISSIPATED_RADIUS);
                }
                case FRONTIER_EMPTY -> {
                    return Optional.of(w.sawHeld ? Bucket.DISSIPATED_HELD
                            : w.sawUnloaded ? Bucket.DISSIPATED_UNLOADED : Bucket.DISSIPATED_VACUUM);
                }
                case POOL_EMPTY -> {
                    // Late outcomes may still refill the pool (addendum 1): wait while EU is in flight.
                    if (w.ledger.inFlight() == 0 && w.age < w.tuning.maxWaveTicks()) {
                        return Optional.of(Bucket.DISSIPATED_HELD);
                    }
                }
                default -> { }
            }
        } else if (s == null && w.ledger.pool() == 0 && w.ledger.inFlight() == 0) {
            return Optional.of(Bucket.DISSIPATED_HELD);
        }
        if (w.age >= w.tuning.maxWaveTicks()) {
            return Optional.of(Bucket.DISSIPATED_TICK_CAP);
        }
        return Optional.empty();
    }

    private static boolean splashing(Wave w) {
        for (int[] pulses : w.ships.values()) {
            if (pulses[0] >= 0) {
                return true;
            }
        }
        return false;
    }

    private void splashShips(Wave w) {
        for (Map.Entry<ShipKey, int[]> e : w.ships.entrySet()) {
            int[] pulses = e.getValue();
            if (pulses[0] < 0) {
                continue; // retired
            }
            if (pulses[0] >= w.tuning.maxSplashPulses()) {
                pulses[0] = -1;
                continue;
            }
            int eu = (int) Math.min(w.ledger.pool(), w.tuning.splashPulseEnergy());
            if (eu <= 0) {
                return;
            }
            boolean ok;
            try {
                ok = splash.splash(w.request.key(), e.getKey(), w.shipCells.get(e.getKey()), eu);
            } catch (RuntimeException failed) {
                countFault();
                ok = false;
            }
            pulses[0] = ok ? pulses[0] + 1 : -1;
        }
    }

    private void sweepCrew(Wave w, DimensionKey dim, Optional<DamageProvenance> prov) {
        if (w.ledger.pool() <= 0) {
            return;
        }
        BlockCell o = w.request.origin();
        WorldPoint centre = new WorldPoint(o.x() + 0.5, o.y() + 0.5, o.z() + 0.5);
        double radius = Math.max(1, w.radius);
        List<EntityImpactPort.BodyHit> found =
                entities.bodiesWithin(dim, centre, radius, PersonnelEffect.LETHAL, prov);
        int struck = 0;
        for (EntityImpactPort.BodyHit hit : found) {
            if (struck >= MAX_BODIES_PER_SWEEP || w.ledger.pool() <= 0) {
                break;
            }
            long id = hit.body().id();
            if (w.struck.contains(id)) {
                continue;
            }
            try {
                if (!centre.equals(hit.point()) && !exposure.clear(dim, centre, hit.point())) continue;
            } catch (RuntimeException unavailable) {
                countFault();
                continue;
            }
            int eu = (int) Math.min(w.ledger.pool(), hit.body().capacity());
            w.ledger.spendFromPool(Bucket.PERSONNEL_RADIAL, eu);
            int applied;
            try {
                applied = entities.radial(dim, id, eu, centre, prov);
            } catch (RuntimeException failed) {
                countFault();
                applied = 0;
            }
            if (applied > 0) {
                w.struck.add(id);
                struck++;
            }
            if (applied < eu) w.ledger.refundToPool(Bucket.PERSONNEL_RADIAL, eu - applied);
        }
    }

    private void end(Wave w, Bucket reason, TickStamp now) {
        if (waves.remove(w.request.key()) == null) {
            return;
        }
        guard(() -> w.ledger.closeRemainder(reason));
        NullstarWaveEnd event = new NullstarWaveEnd(w.request.key(), w.radius, reason, w.ledger.snapshot());
        notify(l -> l.onEnd(event));
        if (endHook.isPresent()) {
            try {
                endHook.orElseThrow().waveEnded(w.request.key(), now);
            } catch (RuntimeException failed) {
                countFault();
            }
        } else {
            closing.put(w.request.key(), now.tick() + NullstarTuning.LEDGER_CLOSE_GRACE_TICKS);
            closedLedgers.put(w.request.key(), w);
        }
    }

    private void notify(java.util.function.Consumer<Listener> call) {
        listener.ifPresent(l -> {
            try {
                call.accept(l);
            } catch (RuntimeException failed) {
                countFault();
            }
        });
    }

    private void guard(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException failed) {
            countFault();
        }
    }

    private void countFault() {
        if (faults < Long.MAX_VALUE) {
            faults++;
        }
    }

    private static final class Wave {
        final NullstarWaveRequest request;
        final NullstarTuning tuning;
        final NullstarFrontier frontier;
        final NullstarLedger ledger;
        final Map<ShipKey, int[]> ships = new LinkedHashMap<>();
        final Map<ShipKey, BlockCell> shipCells = new HashMap<>();
        final Set<Long> struck = new HashSet<>();
        final List<BlockCell> samples = new ArrayList<>();
        int age;
        int radius;
        int brokenSinceLast;
        boolean sawHeld;
        boolean sawUnloaded;

        Wave(NullstarWaveRequest request, NullstarTuning tuning, NullstarFrontier frontier) {
            this.request = request;
            this.tuning = tuning;
            this.frontier = frontier;
            this.ledger = request.ledger();
        }
    }
}
