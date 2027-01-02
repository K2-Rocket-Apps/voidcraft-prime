package dev.voidcraft.domain.weapon.personal;

import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.BlastShell;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.ExplosionVolume;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.personal.AxProfile;
import dev.voidcraft.model.personal.AxReport;
import dev.voidcraft.model.personal.PersonalShotRequest;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** Schedules ordinary primary hits only. P8 commit outcomes, never candidate cells, drive the measurements. */
final class AxShipStress implements DamageOutcomeObserver {
    private record Key(ShipHandle ship, long sequence) { }
    private record Job(PersonalShotRequest shot, ShipHandle ship, ModelPoint origin, ModelPoint contact,
            ModelPoint entry,
            ModelVector direction, int travel, List<BlastShell> bands, int index, int step, int remaining,
            long expires) {
        AxProfile profile() {
            return shot.ax().orElseThrow();
        }

        boolean blast() {
            return !bands.isEmpty();
        }
    }

    /** O(1) running report across the settled segments of one physical ray. */
    private static final class Pending {
        final Job job;
        final int spend;
        ModelPoint wound;
        ModelPoint last;
        int damaged, removed, shield, field, armor, components, depth;
        boolean disconnected, collapsed, truncated;

        Pending(Job job, int spend) {
            this.job = job;
            this.spend = spend;
            last = job.contact;
        }
    }
    private final DamageEngine engine;
    private final ArrayDeque<Job> waiting = new ArrayDeque<>();
    private final Map<Key, Pending> pending = new HashMap<>();
    private final Map<UUID, Integer> used = new HashMap<>();
    private final Map<Integer, List<BlastShell>> shells = new HashMap<>();
    // Large indivisible squared-distance bands borrow future ticks from the same operator.
    private final Map<UUID, Long> resume = new HashMap<>();
    // The first impact on a cold ship can initialize substantial simulation state.
    // Stage its fan until the first committed result, then ramp to the ordinary engine limits.
    private final Map<ShipHandle, Long> warm = new HashMap<>();
    private final Map<ShipHandle, Integer> offered = new HashMap<>();
    private long clock;
    private int admitted;
    private java.util.function.IntSupplier stride = () -> 1;
    private Consumer<AxReport> observer = ignored -> { };

    AxShipStress(DamageEngine engine) {
        this.engine = engine;
        engine.addOutcomeObserver(this);
    }

    void observe(Consumer<AxReport> sink, java.util.function.IntSupplier stride) {
        this.stride = stride;
        observer = sink;
    }

    void tick() {
        clock++;
        used.clear();
        offered.clear();
        warm.values().removeIf(start -> clock - start > 400);
        resume.values().removeIf(until -> until <= clock);
        admitted = 0;
        pending.values().removeIf(p -> clock > p.job.expires);
        // Throttle probes more aggressively than already committed detonations. Even a single
        // 176-band round would otherwise expire after 120 bands under sustained pressure.
        if (waiting.isEmpty() || stride.getAsInt() > 1 && clock % 2 != 0) {
            return;
        }
        for (int n = waiting.size(); n > 0 && admitted < 4; n--) {
            Job job = waiting.removeFirst();
            if (clock <= job.expires && !offer(job)) {
                waiting.addLast(job);
            }
        }
    }

    boolean contact(PersonalShotRequest shot, ShipHandle ship, WorldPoint impact, int energy, double entry) {
        AxProfile p = shot.ax().orElseThrow();
        var frame = engine.boundFrame(ship);
        if (frame.isEmpty() || energy <= 0 || waiting.size() + pending.size() >= 64) {
            return false;
        }
        ShipFrame f = frame.orElseThrow();
        int eu = (int) Math.min(MaterialProfile.MAX_ENERGY, (long) energy * p.multiplier());
        int radius = Math.min(engine.config().maxBlastRadiusCells(), p.radius());
        if (p.mode() == 3 && radius < 1) {
            return false;
        }
        var bands = p.mode() == 3 ? bands(radius) : List.<BlastShell>of();
        int paths = switch (p.mode()) {
            case 1 -> p.budget() < 5 ? 1 : 5;
            case 2 -> 3;
            default -> 1;
        };
        int reach = (int) Math.ceil(shot.shot().rangeMetres() * (1 - Math.max(0, entry)));
        int travel = Math.min(p.depth(), Math.max(1, Math.min(reach, p.cellsPerTick() / paths)));
        var job = new Job(shot, ship, f.toModel(shot.origin()), f.toModel(impact),
                f.toModel(shot.origin().plus(shot.direction().scaled(shot.shot().rangeMetres() * entry))),
                f.toModel(shot.direction()),
                travel, bands, 0, 1, eu, clock + (bands.isEmpty() ? 40 : 600));
        if (offer(job)) {
            return true;
        }
        if (job.blast() || !shot.probe() && waiting.size() < 16) {
            waiting.addLast(job);
            return true;
        }
        return false;
    }

    // A pierced hull transfers the ray's unspent energy into a local breach.
    // Only the initial contacts carry a breach. Subsequent sampling rays remain narrow.
    private int radius(AxProfile profile) {
        int max = engine.config().maxBlastRadiusCells();
        return Math.min(max, switch (profile.mode()) {
            case 0 -> 4;
            case 1 -> 5;
            case 2 -> Math.max(4, Math.min(12, profile.width() / 5));
            default -> profile.radius();
        });
    }

    private List<BlastShell> bands(int radius) {
        return shells.computeIfAbsent(radius, r -> ExplosionVolume.shells(r,
                Math.min(engine.config().maxScanCellsPerHit(), engine.config().budget().maxSinglePlan())));
    }

    private boolean offer(Job job) {
        var p = job.profile();
        var id = job.shot.shooter();
        int reserved = used.getOrDefault(id, 0);
        int work = job.blast() ? (int) ExplosionVolume.shellCellCount(job.bands.get(job.index)) : job.travel;
        Long ready = warm.get(job.ship);
        int stepLimit = ready == null || stride.getAsInt() > 1 ? 1 : (int) Math.min(8, clock - ready + 1);
        if (offered.getOrDefault(job.ship, 0) >= stepLimit || ready == null
                && pending.keySet().stream().anyMatch(k -> k.ship.equals(job.ship))) {
            return false;
        }
        if (resume.containsKey(id) || admitted >= 8 || engine.state().queuedTotal() >= 32
                || engine.state().queuedCount(job.ship.ship()) >= 8
                || reserved + work > p.cellsPerTick() && (reserved > 0 || !job.blast())) {
            return false;
        }
        var frame = engine.boundFrame(job.ship);
        var version = engine.boundFrameVersion(job.ship);
        if (frame.isEmpty() || version.isEmpty()) {
            return false;
        }
        ShipFrame f = frame.orElseThrow();
        var contact = f.toWorld(job.contact);
        int bandsLeft = (job.bands.size() - job.index + job.step - 1) / job.step;
        int energy = job.blast() ? Math.max(1, job.remaining / bandsLeft) : job.remaining;
        long seq = engine.mintRequestSequence(job.ship);
        var request = new DamageRequest(job.ship, version.orElseThrow(), contact, f.toWorld(job.origin),
                Optional.of(f.toWorld(job.direction)), energy, PersonalWeaponSystem.PERSONAL_FREQUENCY_DECI_GHZ,
                job.blast() ? DamageKind.BLAST : DamageKind.RAY, DamageIngress.PRIMARY,
                job.blast() ? radius(p) : 0,
                job.blast() ? 0 : job.travel,
                (job.shot.probe() ? "ax07/probe/" : p.multiplier() == AxProfile.max(1) ? "ax07/max/" : "ax07/")
                        + p.mode() + "/"
                        + job.shot.sequence(), seq,
                job.shot.provenance(), job.blast() ? Optional.of(contact) : Optional.empty(),
                job.blast() ? Optional.of(job.bands.get(job.index)) : Optional.empty());
        if (!job.blast()) request = request.withRayEntry(f.toWorld(job.entry));
        if (!engine.submit(DamageOrigin.SERVER, request).isAvailable()) {
            return false;
        }
        offered.merge(job.ship, 1, Integer::sum);
        admitted++;
        used.put(id, reserved + work);
        if (work > p.cellsPerTick()) {
            resume.put(id, clock + (work + p.cellsPerTick() - 1) / p.cellsPerTick());
        }
        pending.put(new Key(job.ship, seq), new Pending(job, energy));
        return true;
    }

    private void continueBlast(Job job, int index, int step, int energy) {
        waiting.addLast(new Job(job.shot, job.ship, job.origin, job.contact, job.entry, job.direction, 0,
                job.bands, index, step, energy, job.expires));
    }

    @Override
    public void onDamageOutcome(DamageOutcome outcome) {
        var request = outcome.queued().request();
        Pending match = pending.remove(new Key(request.ship(), request.sequence()));
        if (match == null) {
            return;
        }
        Job job = match.job;
        var plan = outcome.plan().orElse(null);
        var frame = engine.boundFrame(job.ship);
        if (frame.isEmpty()) {
            return;
        }
        ShipFrame f = frame.orElseThrow();
        var first = f.toWorld(job.contact);

        if (plan != null) {
            warm.putIfAbsent(job.ship, clock);
            for (var change : plan.integrityChanges()) {
                BlockCell cell = change.cell();
                var point = new ModelPoint(cell.x() + .5, cell.y() + .5, cell.z() + .5);
                int d = (int) Math.ceil(Math.sqrt(Math.pow(point.x() - job.contact.x(), 2)
                        + Math.pow(point.y() - job.contact.y(), 2) + Math.pow(point.z() - job.contact.z(), 2)));
                if (match.wound == null) match.wound = point;
                if (d >= match.depth) {
                    match.last = point;
                    match.depth = d;
                }
            }
            match.removed += (int) plan.mutations().stream()
                    .filter(BlockMutation.RemoveBlock.class::isInstance).count();
            match.damaged += plan.integrityChanges().size();
            match.shield += plan.energy().shieldAbsorbed();
            match.field += plan.energy().fieldAbsorbed();
            match.armor += plan.energy().armorSpent();
            match.components += plan.componentStrikes().size();
            match.disconnected |= plan.split().verdict() == PartitionVerdict.DISCONNECTED;
            match.collapsed |= outcome.shield().map(s -> s.collapsedThisImpact()).orElse(false);
            match.truncated |= plan.truncated();
            if (outcome.nextSequence() != 0) {
                pending.put(new Key(request.ship(), outcome.nextSequence()), match);
                return;
            }
            if (!job.blast() && !job.shot.probe() && job.profile().multiplier() == AxProfile.max(1)
                    && match.removed > 0 && outcome.availableExit() > 0 && radius(job.profile()) > 0) {
                // Use the first actual wound, not the shield's contact point or the shooter's later aim.
                var center = match.wound;
                waiting.addFirst(new Job(job.shot, job.ship, job.origin, center, center, job.direction, 0,
                        bands(radius(job.profile())), 0, 1, outcome.availableExit(), clock + 600));
            } else if (job.blast() && job.index + job.step < job.bands.size() && job.remaining > match.spend) {
                int left = job.remaining - match.spend;
                // After a confirmed core hit, interleave two disjoint sets of bands. They share
                // the same shooter budget, ship admission, throttle and original energy packet.
                if (job.index == 0 && job.bands.size() > 2 && job.profile().cellsPerTick() == 250
                        && waiting.size() + pending.size() <= 62 && left > 1) {
                    int firstShare = (int) ((long) left * (job.bands.size() / 2) / (job.bands.size() - 1));
                    continueBlast(job, 1, 2, firstShare);
                    continueBlast(job, 2, 2, left - firstShare);
                } else {
                    continueBlast(job, job.index + job.step, job.step, left);
                }
            }
        }
        observer.accept(new AxReport(job.shot.shooter(), job.shot.dimension(), job.ship.ship().value(),
                job.profile(), first, f.toWorld(match.last), match.damaged, match.removed,
                match.shield, match.field, match.armor, match.components, match.disconnected, match.collapsed,
                plan != null && !job.blast() && !match.truncated && match.removed > 1 && outcome.availableExit() > 0,
                plan == null, waiting.size() + engine.state().queuedTotal(), match.depth));
    }
}
