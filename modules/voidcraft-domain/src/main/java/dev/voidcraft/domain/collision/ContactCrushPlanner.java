package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.ContactCrushView.Revision;
import dev.voidcraft.domain.collision.ContactDamagePlan.Change;
import dev.voidcraft.domain.collision.ContactDamagePlan.Stop;
import dev.voidcraft.domain.collision.ContactEpisodeBook.SliceRef;
import dev.voidcraft.domain.damage.MechanicalCellDamage;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Barrier;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.model.collision.CollisionCalibration;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalWork;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Bounded normal-crush proposals over resident data. Previewing a slice changes neither cells nor the ledger. */
@CalledOn(ThreadRole.GAME)
public final class ContactCrushPlanner {
    /** D1 can supply bounded local support data. The neutral multiplier is one. */
    @FunctionalInterface
    public interface SupportWeight {
        double multiplier(ContactPatch patch, ContactPatch.Column column, BlockCell cell);
    }

    /**
     * Issue #677 (D1): how much harder a cell is to yield because of what stands behind and beside it. The load's
     * force is divided by it, so support decides whether a cell yields and never how much work exists.
     */
    @FunctionalInterface
    public interface Backing {
        /** No support model: every cell yields at its own material's pressure. */
        Backing NONE = (view, patch, revision, cell, tick) -> 1;

        double yieldMultiplier(ContactCrushView view, ContactPatch patch, Revision revision, BlockCell cell,
                TickStamp tick);
    }

    /** Remaining scan and mutation room supplied by one hit and its caller's tick admission. */
    public record Limits(int scans, int mutations) {
        public Limits {
            if (scans < 0 || scans > DamageConfig.SCAN_CEILING || mutations < 0
                    || mutations > DamageBudget.forTier(DamageTier.M).maxSinglePlan()) {
                throw new IllegalArgumentException("contact slice limits exceed the damage budgets");
            }
        }
    }

    private record Expected(BlockTypeId type, Sample sample) {
        boolean matches(Sample current) {
            return type.equals(current.type()) && (sample == null || sample.equals(current));
        }
    }

    private record Head(int column, int offset, Expected expected) {
        Head deeper() { return new Head(column, offset + 1, null); }
    }

    private record Weighted(Head head, long weight, double fraction, BlockCell cell) { }
    private record Allocation(Head head, long work) { }

    /**
     * Issue #679 (D3): one pulse's structural shock on a patch's hull, read on the revision the crush is planned on.
     *
     * @param patch the patch
     * @param revision its hull revision
     * @param share the joules reserved for shock
     * @param tick now
     * @return the strikes, within the share
     */
    public StructuralShock.Result shock(ContactPatch patch, Revision revision, long share, TickStamp tick) {
        return shock(patch, revision, share, tick, java.util.Set.of());
    }

    /**
     * @param patch the patch
     * @param revision its hull revision
     * @param share the joules reserved for shock
     * @param tick now
     * @param crushed the cells the slice's crush changes, which the shock passes through without striking
     * @return the strikes, within the share
     */
    public StructuralShock.Result shock(ContactPatch patch, Revision revision, long share, TickStamp tick,
            java.util.Set<BlockCell> crushed) {
        List<BlockCell> seeds = patch.columns().stream()
                .map(ContactPatch.Column::exterior).toList();
        return StructuralShock.plan(view, mechanical, patch.target(), revision, seeds, share, tick, crushed);
    }

    /**
     * An immutable checkpoint for an episode/patch. An interrupted wave retains its original integer allocation,
     * so shrinking the scan or mutation budget changes where execution pauses and not how the work is distributed.
     */
    public static final class Cursor {
        private final ContactPatch patch;
        private final Revision revision;
        private final long normal;
        private final Joules tangential;
        private final long sequence;
        private final boolean reconciled;
        private final List<Allocation> wave;
        private final int position;
        private final List<Head> nextWave;
        private final boolean waveProgress;
        private final int exits;
        private final int stops;

        private Cursor(ContactPatch patch, Revision revision, long normal, Joules tangential, long sequence,
                boolean reconciled, List<Allocation> wave, int position, List<Head> nextWave, boolean waveProgress,
                int exits, int stops) {
            this.patch = patch;
            this.revision = revision;
            this.normal = normal;
            this.tangential = tangential;
            this.sequence = sequence;
            this.reconciled = reconciled;
            this.wave = wave;
            this.position = position;
            this.nextWave = List.copyOf(nextWave);
            this.waveProgress = waveProgress;
            this.exits = exits;
            this.stops = stops;
        }

        public ContactPatch patch() { return patch; }
        public Revision revision() { return revision; }
        public Joules normalWork() { return new Joules(normal); }
        public Joules tangentialWork() { return tangential; }
        public long sequence() { return sequence; }

        Cursor afterCommit(Revision before, Revision committed, boolean structureChanged, long minimum) {
            Objects.requireNonNull(committed);
            if (!before.equals(revision) || (!structureChanged && !before.equals(committed))
                    || (structureChanged && (before.lifetime() != committed.lifetime()
                    || committed.structure() - 1 != before.structure()))) {
                throw new IllegalArgumentException("commit revision does not match the contact slice");
            }
            return new Cursor(patch, committed, normal, tangential, minimum, reconciled, wave, position, nextWave,
                    waveProgress, exits, stops);
        }
    }

    private final ContactCrushView view;
    private final MechanicalCellDamage mechanical;
    private final SupportWeight support;
    private final Backing backing;
    private final java.util.function.Supplier<Optional<HullFieldSystem>> fields;
    private final java.util.function.Supplier<Optional<CollisionCalibration>> calibration;

    public ContactCrushPlanner(ContactCrushView view, MechanicalCellDamage mechanical) {
        this(view, mechanical, (patch, column, cell) -> 1);
    }

    public ContactCrushPlanner(ContactCrushView view, MechanicalCellDamage mechanical, SupportWeight support) {
        this(view, mechanical, support, Backing.NONE);
    }

    public ContactCrushPlanner(ContactCrushView view, MechanicalCellDamage mechanical, SupportWeight support,
            Backing backing) {
        this(view, mechanical, support, backing, Optional::empty, Optional::empty);
    }

    /** Re-read the server calibration and field attachment once per slice, including after a config reload. */
    public ContactCrushPlanner(ContactCrushView view, MechanicalCellDamage mechanical, SupportWeight support,
            Backing backing, java.util.function.Supplier<Optional<HullFieldSystem>> fields,
            java.util.function.Supplier<Optional<CollisionCalibration>> calibration) {
        this.fields = Objects.requireNonNull(fields);
        this.calibration = Objects.requireNonNull(calibration);
        this.view = Objects.requireNonNull(view);
        this.mechanical = Objects.requireNonNull(mechanical);
        this.support = Objects.requireNonNull(support);
        this.backing = Objects.requireNonNull(backing);
    }

    public Cursor start(EpisodeRecord episode, ContactPatch patch, Revision revision, Joules normal,
            Joules tangential) {
        requireEpisode(episode, patch);
        return atSurface(patch, revision, normal.value(), tangential, episode.nextSlice(), false);
    }

    /**
     * Rebind after the caller authorizes a new structure snapshot of the same incarnation. Restart at the witnessed
     * exterior with only the residual work. This rechecks prior occlusion if a weapon or repair changed the path.
     */
    public Cursor reconcile(Cursor acknowledged, Revision revision) {
        Revision before = acknowledged.revision;
        if (revision.lifetime() < before.lifetime()
                || revision.lifetime() == before.lifetime() && revision.structure() <= before.structure()) {
            throw new IllegalArgumentException("reconciliation requires a newer surface snapshot");
        }
        return atSurface(acknowledged.patch, revision, acknowledged.normal, acknowledged.tangential,
                acknowledged.sequence, true);
    }

    /** Keep the pre-preview frontier after an acknowledged full rollback consumed the old cause sequence. */
    public Cursor retryAfterRollback(Cursor cursor, EpisodeRecord episode) {
        requireEpisode(episode, cursor.patch);
        if (episode.nextSlice() - 1 != cursor.sequence || episode.slices().stream().noneMatch(
                slice -> slice.sequence() == cursor.sequence
                        && slice.state() == EpisodeRecord.SliceState.ROLLED_BACK)) {
            throw new IllegalArgumentException("episode does not acknowledge this cursor's rollback");
        }
        return cursor.afterCommit(cursor.revision, cursor.revision, false, episode.nextSlice());
    }

    /**
     * Issue #669 (C2): carry a cursor past a slice its own side took nothing from, because the other hull's share
     * committed (or this side's was refused) under that sequence. The frontier and the structure revision are this
     * hull's and did not change.
     *
     * @param cursor the cursor planned under the settled sequence
     * @param episode the episode after the slice settled
     * @return the same frontier at the episode's next sequence
     */
    public Cursor resequence(Cursor cursor, EpisodeRecord episode) {
        requireEpisode(episode, cursor.patch);
        boolean targetIsA = cursor.patch.target().equals(episode.a());
        if (episode.nextSlice() - 1 != cursor.sequence || episode.awaitingSettlement()
                || episode.slices().stream().noneMatch(slice -> slice.sequence() == cursor.sequence
                && slice.state() != EpisodeRecord.SliceState.RESERVED
                && (targetIsA ? slice.consumedA() : slice.consumedB()) == 0)) {
            throw new IllegalArgumentException("episode did not settle this cursor's sequence without it");
        }
        return cursor.afterCommit(cursor.revision, cursor.revision, false, episode.nextSlice());
    }

    /**
     * Issue #669 (C2): the crush front a patch presents along its own inward normal, outermost layer first, for
     * {@link CoupledCrushFront#split}. Layer {@code d} is the cells at depth {@code d} of every column: its work is
     * the work left in those cells (integrity already lost is not counted again), its yield the weakest of them. A
     * rigid or protected cell is a layer that never yields; an empty depth is skipped. Read-only.
     *
     * @param patch the patch
     * @param revision the hull revision the patch was bound under
     * @param tick the tick of the read
     * @param depth the most layers to read
     * @return the layers, empty when the hull could not be read
     */
    public List<CoupledCrushFront.Layer> front(ContactPatch patch, Revision revision, TickStamp tick, int depth) {
        List<CoupledCrushFront.Layer> layers = new ArrayList<>();
        for (int d = 0; d < depth; d++) {
            long yieldPa = Long.MAX_VALUE;
            long work = 0;
            boolean any = false;
            var seen = new java.util.HashSet<BlockCell>();
            for (var path : patch.paths()) {
                if (d >= path.spans().size()) {
                    continue;
                }
                BlockCell cell = path.spans().get(d).cell();
                if (!seen.add(cell)) {
                    continue;
                }
                any = true;
                var read = view.sample(patch.target(), revision, cell, tick);
                if (!read.isAvailable()) {
                    return List.of();
                }
                var data = read.orElseThrow();
                if (!data.surface().occupied() || !data.material().contact()) {
                    continue;
                }
                double area = path.column().areaSquareMetres();
                var load = new MechanicalWork.Load(MechanicalWork.Mode.COMPRESSION, MechanicalWork.Loading.DYNAMIC,
                        area * 4.0 * dev.voidcraft.model.collision.MechanicalMaterialProfile.MAX_YIELD_PA, area);
                var prediction = mechanical.plan(patch.target().ship(), cell, data.material(),
                        data.protectedCell(), load, new Joules(Long.MAX_VALUE / 4));
                if (prediction.contact() instanceof Deformable deformable) {
                    yieldPa = Math.min(yieldPa, deformable.profile().impactYieldPa());
                    work = Math.addExact(work, prediction.consumed().value());
                } else if (prediction.contact() != Barrier.NO_CONTACT) {
                    work = Math.max(work, 1);
                }
            }
            if (!any) {
                break;
            }
            layers.add(new CoupledCrushFront.Layer(yieldPa, work));
        }
        return List.copyOf(layers);
    }

    /**
     * Issue #676 (C9): the mechanical profile of a patch's first surface cell, which a scrape shares its work by.
     * Empty when the cell is not resident, not occupied, or does not deform (it is then rigid).
     */
    public Optional<dev.voidcraft.model.collision.MechanicalMaterialProfile> surface(ContactPatch patch,
            Revision revision, TickStamp tick) {
        BlockCell cell = patch.paths().get(0).spans().get(0).cell();
        var read = view.sample(patch.target(), revision, cell, tick);
        if (!read.isAvailable() || read.orElseThrow().protectedCell() || !read.orElseThrow().surface().occupied()) {
            return Optional.empty();
        }
        return mechanical.profileOf(read.orElseThrow().material());
    }

    private Cursor atSurface(ContactPatch patch, Revision revision, long normal, Joules tangential, long minimum,
            boolean reconciled) {
        Objects.requireNonNull(revision);
        Objects.requireNonNull(tangential);
        List<Head> heads = new ArrayList<>();
        for (int i = 0; i < patch.paths().size(); i++) {
            heads.add(new Head(i, 0, null));
        }
        return new Cursor(patch, revision, normal, tangential, minimum, reconciled, List.of(), 0, heads, false, 0, 0);
    }

    /**
     * Preview the next slice against the current durable episode snapshot. The caller reserves exactly the spent
     * work under the returned cause and adopts the proposed cursor only after successful settlement.
     */
    public ContactDamagePlan plan(EpisodeRecord episode, Cursor cursor, Limits limits, TickStamp tick) {
        ContactPatch patch = cursor.patch;
        requireEpisode(episode, patch);
        SliceRef slice = new SliceRef(episode.id(), episode.nextSlice());
        var target = patch.target();
        if (!target.equals(episode.a()) && episode.b().filter(target::equals).isEmpty()) {
            return stopped(slice, cursor, Stop.WRONG_INCARNATION, 0, limits);
        }
        long pending = episode.ledger().pending();
        if (episode.state().terminal() || episode.state() == EpisodeState.DEFERRED || episode.awaitingSettlement()
                || slice.slice() != cursor.sequence
                || cursor.normal > pending || cursor.tangential.value() > pending - cursor.normal) {
            return stopped(slice, cursor, Stop.WORK_UNAVAILABLE, 0, limits);
        }
        if (cursor.normal == 0) {
            return stopped(slice, cursor, Stop.WORK_EXHAUSTED, 0, limits);
        }
        if (limits.scans() == 0 || limits.mutations() == 0) {
            return stopped(slice, cursor, Stop.TICK_LIMIT, 0, limits);
        }
        var read = view.revision(target);
        if (!read.isAvailable()) {
            return stopped(slice, cursor, fault(read.fault().orElseThrow().code()), 0, limits);
        }
        if (!read.orElseThrow().equals(cursor.revision)) {
            return stopped(slice, cursor, Stop.STALE_REVISION, 0, limits);
        }
        return new Resolve(slice, cursor, limits, tick).run();
    }

    private static void requireEpisode(EpisodeRecord episode, ContactPatch patch) {
        if (!episode.id().equals(patch.episode())) {
            throw new IllegalArgumentException("patch belongs to a different episode");
        }
    }

    /** B5 preflight before the atomic commit, under the same fixed game-thread view as damage admission. */
    public Optional<Stop> revalidate(ContactDamagePlan plan, TickStamp tick) {
        return plan.revalidate(view, mechanical, tick).map(ContactDamagePlan.Refusal::stop);
    }

    private final class Resolve {
        private final SliceRef slice;
        private final Cursor before;
        private final Limits limits;
        private final TickStamp tick;
        private final ContactPolarization polarization;
        private List<Allocation> wave;
        private List<Head> nextWave;
        private final List<Change> changes = new ArrayList<>();
        private int position;
        private int scanned;
        private int units;
        private int exits;
        private int stops;
        private long remaining;
        private boolean progress;

        Resolve(SliceRef slice, Cursor before, Limits limits, TickStamp tick) {
            this.slice = slice;
            this.before = before;
            this.limits = limits;
            this.tick = tick;
            this.polarization = new ContactPolarization(fields.get(), calibration.get());
            this.wave = before.wave.isEmpty() ? apportion(before.patch, before.nextWave, before.normal) : before.wave;
            this.nextWave = before.wave.isEmpty() ? new ArrayList<>() : new ArrayList<>(before.nextWave);
            this.position = before.position;
            this.exits = before.exits;
            this.stops = before.stops;
            this.remaining = before.normal;
            this.progress = before.waveProgress;
        }

        ContactDamagePlan run() {
            while (true) {
                ContactDamagePlan done = wave();
                if (done != null) {
                    return done;
                }
            }
        }

        /** One wave; {@code null} when a starved front was concentrated and the slice goes on. */
        private ContactDamagePlan wave() {
            while (position < wave.size() && remaining > 0) {
                if (scanned == limits.scans()) {
                    return finish(Stop.SCAN_LIMIT, false);
                }
                if (units == limits.mutations()) {
                    return finish(Stop.MUTATION_LIMIT, false);
                }
                Allocation allocation = wave.get(position);
                Head head = allocation.head();
                var path = before.patch.paths().get(head.column());
                var span = path.spans().get(head.offset());
                BlockCell cell = span.cell();
                scanned++;
                var result = view.sample(before.patch.target(), before.revision, cell, tick);
                if (!result.isAvailable()) {
                    return stopped(slice, before, fault(result.fault().orElseThrow().code()), scanned, limits);
                }
                var cellData = result.orElseThrow();
                if (cellData.protectedCell()) {
                    return stopped(slice, before, Stop.PROTECTED, scanned, limits);
                }
                if (cellData.surface() == SurfaceCellState.UNKNOWN
                        || cellData.surface() == SurfaceCellState.OCCUPIED_EXPOSURE_UNKNOWN) {
                    return stopped(slice, before, Stop.NONRESIDENT, scanned, limits);
                }
                Sample sample = cellData.material();
                if (head.expected() != null && !head.expected().matches(sample)) {
                    return stopped(slice, before, Stop.CHANGED_PROFILE, scanned, limits);
                }
                if (!before.patch.transmitted() && head.offset() == 0 && head.expected() == null
                        && cellData.surface() != SurfaceCellState.EXTERIOR
                        && !(before.reconciled && cellData.surface() == SurfaceCellState.EMPTY)) {
                    return stopped(slice, before, Stop.CHANGED_PROFILE, scanned, limits);
                }
                boolean overlaps = sample.shape().stream()
                        .anyMatch(shape -> path.intersects(span, before.patch.inwardNormal(), shape));
                if (!overlaps) {
                    if (head.offset() == 0 && !before.reconciled) {
                        return stopped(slice, before, Stop.CHANGED_PROFILE, scanned, limits);
                    }
                    next(head.deeper(), path);
                    progress = true;
                    position++;
                    continue;
                }
                if (!cellData.surface().occupied()) {
                    return stopped(slice, before, Stop.CHANGED_PROFILE, scanned, limits);
                }
                double area = path.column().areaSquareMetres();
                // Issue #676 (C9): a slide's track wears its surface in shear; every other patch crushes.
                double supported = backing.yieldMultiplier(view, before.patch, before.revision, cell, tick);
                if (!(supported > 0) || !Double.isFinite(supported)) {
                    throw new IllegalArgumentException("support multiplier must be finite and positive");
                }
                var load = new MechanicalWork.Load(before.patch.scrape() ? MechanicalWork.Mode.SHEAR
                        : MechanicalWork.Mode.COMPRESSION, MechanicalWork.Loading.DYNAMIC,
                        area * before.patch.pressurePa() / supported, area);
                long offer = Math.min(allocation.work(), remaining);
                Optional<ContactPolarization.Debit> absorption = head.offset() == 0 && head.expected() == null
                        && !before.patch.transmitted()
                        && cellData.surface() == SurfaceCellState.EXTERIOR
                        ? polarization.preview(before.patch.target(), cell, sample, offer, tick) : Optional.empty();
                long absorbed = absorption.map(ContactPolarization.Debit::joules).orElse(0L);
                var prediction = mechanical.plan(before.patch.target().ship(), cell, sample, false, load,
                        new Joules(offer - absorbed));
                if (prediction.contact() == Barrier.NO_CONTACT) {
                    if (head.offset() == 0 && !before.reconciled) {
                        return stopped(slice, before, Stop.CHANGED_PROFILE, scanned, limits);
                    }
                    next(head.deeper(), path);
                    progress = true;
                } else if (!prediction.yielded()) {
                    stops++;
                    progress = true;
                } else if (prediction.integrityChange().isEmpty()) {
                    nextWave.add(new Head(head.column(), head.offset(), new Expected(sample.type(), sample)));
                } else {
                    var integrity = prediction.integrityChange().orElseThrow();
                    List<ComponentStrike> strikes = strikes(cellData, integrity);
                    if (1 + strikes.size() > limits.mutations() - units) {
                        return finish(Stop.MUTATION_LIMIT, false);
                    }
                    var profile = ((Deformable) prediction.contact()).profile();
                    changes.add(new Change(sample, profile, load, integrity, prediction.mutation(), strikes,
                            prediction.consumed()));
                    remaining -= prediction.consumed().value();
                    units += 1 + strikes.size();
                    progress = true;
                    var mutation = prediction.mutation().orElse(null);
                    if (mutation instanceof BlockMutation.RemoveBlock) {
                        next(head.deeper(), path);
                    } else {
                        Expected expected = mutation instanceof BlockMutation.SetBlock remnant
                                ? new Expected(remnant.type(), null) : new Expected(sample.type(), sample);
                        nextWave.add(new Head(head.column(), head.offset(), expected));
                    }
                }
                // Only accept a debit after the mutation budget admitted this entire cell.
                if (prediction.contact() != Barrier.NO_CONTACT && absorption.isPresent()) {
                    polarization.accept(absorption.get());
                    remaining -= absorbed;
                    progress = true;
                }
                position++;
            }
            Stop stop = remaining == 0 ? Stop.WORK_EXHAUSTED
                    : nextWave.isEmpty() ? Stop.FRONT_STOPPED
                    : progress ? Stop.LAYER_BOUNDARY : Stop.NO_PROGRESS;
            if (stop == Stop.NO_PROGRESS && nextWave.size() > 1) {
                // A wide front (a flat hull meeting the ground) can split its work so thinly that no cell takes a
                // whole integrity point. The load is the same; it goes to the leading half of the front, in the
                // apportion order (first contact first), until some cell yields or one head is left.
                List<Head> leading = List.copyOf(nextWave.subList(0, (nextWave.size() + 1) / 2));
                wave = apportion(before.patch, leading, remaining);
                nextWave = new ArrayList<>();
                position = 0;
                progress = false;
                return null;
            }
            if (stop == Stop.NO_PROGRESS) {
                stops += nextWave.size();
            }
            return finish(stop, true);
        }

        private void next(Head head, ContactPatch.Path path) {
            if (head.offset() == path.spans().size()) {
                exits++;
            } else {
                nextWave.add(head);
            }
        }

        private ContactDamagePlan finish(Stop stop, boolean completeWave) {
            var next = new Cursor(before.patch, before.revision, remaining, before.tangential, before.sequence,
                    before.reconciled, completeWave ? List.of() : wave, completeWave ? 0 : position, nextWave,
                    !completeWave && progress, exits, stops);
            return new ContactDamagePlan(slice, before.revision, changes, next, before.normal, stop, scanned, limits,
                    exits, stops, polarization.debits());
        }
    }

    static List<ComponentStrike> strikes(ContactCrushView.Cell cell, BlockIntegrityChange integrity) {
        List<ComponentStrike> strikes = new ArrayList<>();
        for (var occupant : cell.occupants()) {
            var after = MechanicalCellDamage.occupantAfter(occupant.health(), integrity);
            if (!after.equals(occupant.health())) {
                strikes.add(new ComponentStrike(occupant.key(), integrity.cell(), occupant.health(), after));
            }
        }
        return strikes;
    }

    private List<Allocation> apportion(ContactPatch patch, List<Head> heads, long remaining) {
        List<Weighted> ordered = new ArrayList<>(heads.size());
        long sum = 0;
        for (Head head : heads) {
            var path = patch.paths().get(head.column());
            var column = path.column();
            var cell = path.spans().get(head.offset()).cell();
            double multiplier = support.multiplier(patch, column, cell);
            if (!(multiplier > 0 && multiplier <= 64)) {
                throw new IllegalArgumentException("support multiplier outside (0, 64]");
            }
            long weight = Math.max(1, Math.round(1_000_000 * column.areaSquareMetres()
                    * column.depthMetres() * multiplier));
            ordered.add(new Weighted(head, weight, column.firstFraction(), cell));
            sum += weight;
        }
        ordered.sort(Comparator.comparingDouble(Weighted::fraction)
                .thenComparing(Comparator.comparingLong(Weighted::weight).reversed())
                .thenComparing(Weighted::cell, ContactPatch.CELL_ORDER));
        var result = new ArrayList<Allocation>(ordered.size());
        BigInteger totalWork = BigInteger.valueOf(remaining);
        BigInteger totalWeight = BigInteger.valueOf(sum);
        long cumulative = 0;
        long awarded = 0;
        for (Weighted entry : ordered) {
            cumulative += entry.weight();
            long throughHere = totalWork.multiply(BigInteger.valueOf(cumulative)).divide(totalWeight).longValueExact();
            result.add(new Allocation(entry.head(), throughHere - awarded));
            awarded = throughHere;
        }
        return List.copyOf(result);
    }

    private static ContactDamagePlan stopped(SliceRef slice, Cursor before, Stop stop, int scanned, Limits limits) {
        return new ContactDamagePlan(slice, before.revision, List.of(), before, before.normal, stop, scanned, limits,
                before.exits, before.stops);
    }

    static Stop fault(FaultCode code) {
        return code == FaultCode.EPOCH_SUPERSEDED ? Stop.WRONG_INCARNATION : Stop.NONRESIDENT;
    }
}
