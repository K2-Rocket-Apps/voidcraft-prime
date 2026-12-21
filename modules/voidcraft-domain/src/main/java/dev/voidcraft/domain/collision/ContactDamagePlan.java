package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.ContactCrushPlanner.fault;
import static dev.voidcraft.domain.collision.ContactCrushPlanner.strikes;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.damage.MechanicalCellDamage;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import dev.voidcraft.domain.collision.ContactCrushView.Revision;
import dev.voidcraft.domain.collision.ContactEpisodeBook.SliceRef;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalMaterialProfile;
import dev.voidcraft.model.collision.MechanicalWork;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;

/** Server-internal proposal for one atomic CONTACT transaction (B5). All work amounts are whole joules. */
public final class ContactDamagePlan {
    public static final int SCHEMA_VERSION = 1;

    public enum Stop {
        /** A complete wave of the front. A later slice can enter cells opened by this one. */
        LAYER_BOUNDARY,
        SCAN_LIMIT,
        MUTATION_LIMIT,
        TICK_LIMIT,
        NONRESIDENT,
        STALE_REVISION,
        WRONG_INCARNATION,
        CHANGED_PROFILE,
        PROTECTED,
        WORK_UNAVAILABLE,
        /** Every column hit the end of measured overlap or stopped against a rigid/below-yield cell. */
        FRONT_STOPPED,
        /** No eligible cell could retain another whole point of integrity damage. */
        NO_PROGRESS,
        WORK_EXHAUSTED
    }

    /**
     * One sampled cell's exact expected material, load, previous integrity and proposed result. Component strikes
     * name only eligible occupants whose health would change, priced by the same rule as weapon damage.
     */
    public record Change(Sample expected, MechanicalMaterialProfile profile, MechanicalWork.Load load,
            BlockIntegrityChange integrity, Optional<BlockMutation> block, List<ComponentStrike> components,
            Joules work) {
        public Change {
            components = List.copyOf(components);
        }
    }

    public record Refusal(Stop stop, Optional<BlockCell> cell) { }

    /** Rechecks only changed cells against authoritative material, integrity and component state. */
    public Optional<Refusal> revalidate(ContactCrushView view, MechanicalCellDamage mechanical, TickStamp tick) {
        var target = patch().target();
        var current = view.revision(target);
        if (!current.isAvailable()) {
            return Optional.of(new Refusal(fault(current.fault().orElseThrow().code()), Optional.empty()));
        }
        if (!current.orElseThrow().equals(revision())) {
            return Optional.of(new Refusal(Stop.STALE_REVISION, Optional.empty()));
        }
        for (var debit : absorption) {
            var sampled = view.sample(target, revision(), debit.cell(), tick);
            if (!sampled.isAvailable()) {
                return Optional.of(new Refusal(fault(sampled.fault().orElseThrow().code()), Optional.of(debit.cell())));
            }
            var data = sampled.orElseThrow();
            if (data.protectedCell() || data.surface() != dev.voidcraft.domain.surface.SurfaceCellState.EXTERIOR
                    || !data.material().equals(debit.expected())) {
                return Optional.of(new Refusal(data.protectedCell() ? Stop.PROTECTED : Stop.CHANGED_PROFILE,
                        Optional.of(debit.cell())));
            }
        }
        for (Change change : changes()) {
            BlockCell cell = change.integrity().cell();
            var sampled = view.sample(target, revision(), cell, tick);
            if (!sampled.isAvailable()) {
                return Optional.of(new Refusal(fault(sampled.fault().orElseThrow().code()), Optional.of(cell)));
            }
            var data = sampled.orElseThrow();
            if (data.protectedCell()) {
                return Optional.of(new Refusal(Stop.PROTECTED, Optional.of(cell)));
            }
            if (!data.surface().occupied() || !data.material().equals(change.expected())) {
                return Optional.of(new Refusal(Stop.CHANGED_PROFILE, Optional.of(cell)));
            }
            var prediction = mechanical.plan(target.ship(), cell, data.material(), false, change.load(),
                    change.work());
            if (!prediction.contact().equals(new Deformable(change.profile()))
                    || !prediction.integrityChange().equals(Optional.of(change.integrity()))
                    || !prediction.mutation().equals(change.block())
                    || !prediction.consumed().equals(change.work())
                    || !strikes(data, change.integrity()).equals(change.components())) {
                return Optional.of(new Refusal(Stop.CHANGED_PROFILE, Optional.of(cell)));
            }
        }
        for (StructuralShock.Strike strike : shocks) {
            BlockCell cell = strike.cell();
            var sampled = view.sample(target, revision(), cell, tick);
            if (!sampled.isAvailable()) {
                return Optional.of(new Refusal(fault(sampled.fault().orElseThrow().code()), Optional.of(cell)));
            }
            var data = sampled.orElseThrow();
            if (data.protectedCell()) {
                return Optional.of(new Refusal(Stop.PROTECTED, Optional.of(cell)));
            }
            var quote = mechanical.shockQuote(target.ship(), cell, data.material(), false);
            if (!data.surface().occupied() || !data.material().equals(strike.expected()) || quote.isEmpty()
                    || quote.get().before() != strike.integrity().before()
                    || quote.get().maximum() != strike.integrity().maximum()
                    || !strikes(data, strike.integrity()).equals(strike.components())) {
                return Optional.of(new Refusal(Stop.CHANGED_PROFILE, Optional.of(cell)));
            }
        }
        return Optional.empty();
    }

    private final SliceRef slice;
    private final Revision revision;
    private final List<ContactPolarization.Debit> absorption;
    private final List<Change> changes;
    private final List<StructuralShock.Strike> shocks;
    private final ContactCrushPlanner.Cursor next;
    private final Joules authorized;
    private final Joules spent;
    private final Stop stop;
    private final int scanned;
    private final int scanLimit;
    private final int mutationLimit;
    private final int exitedColumns;
    private final int stoppedColumns;

    ContactDamagePlan(SliceRef slice, Revision revision, List<Change> changes, ContactCrushPlanner.Cursor next,
            long authorized, Stop stop, int scanned, ContactCrushPlanner.Limits limits,
            int exitedColumns, int stoppedColumns) {
        this(slice, revision, changes, List.of(), next, authorized, stop, scanned, limits, exitedColumns,
                stoppedColumns, List.of());
    }

    ContactDamagePlan(SliceRef slice, Revision revision, List<Change> changes, ContactCrushPlanner.Cursor next,
            long authorized, Stop stop, int scanned, ContactCrushPlanner.Limits limits,
            int exitedColumns, int stoppedColumns, List<ContactPolarization.Debit> absorption) {
        this(slice, revision, changes, List.of(), next, authorized, stop, scanned, limits, exitedColumns,
                stoppedColumns, absorption);
    }

    private ContactDamagePlan(SliceRef slice, Revision revision, List<Change> changes,
            List<StructuralShock.Strike> shocks, ContactCrushPlanner.Cursor next, long authorized, Stop stop,
            int scanned, ContactCrushPlanner.Limits limits, int exitedColumns, int stoppedColumns,
            List<ContactPolarization.Debit> absorption) {
        this.absorption = List.copyOf(absorption);
        this.slice = slice;
        this.revision = revision;
        this.changes = List.copyOf(changes);
        this.shocks = List.copyOf(shocks);
        this.next = next;
        long shockWork = 0;
        for (StructuralShock.Strike strike : this.shocks) {
            shockWork = Math.addExact(shockWork, strike.work().value());
        }
        this.authorized = new Joules(Math.addExact(authorized, shockWork));
        this.spent = new Joules(Math.addExact(authorized - next.normalWork().value(), shockWork));
        this.stop = stop;
        this.scanned = scanned;
        this.scanLimit = limits.scans();
        this.mutationLimit = limits.mutations();
        this.exitedColumns = exitedColumns;
        this.stoppedColumns = stoppedColumns;
        long work = fieldWork();
        for (Change change : changes) {
            work = Math.addExact(work, change.work().value());
        }
        work = Math.addExact(work, shockWork);
        if (work != spent.value() || scanned > scanLimit || mutationUnits() > mutationLimit) {
            throw new IllegalArgumentException("unbalanced or over-budget contact plan");
        }
    }

    /**
     * Issue #679 (D3): this slice carrying one pulse's structural shock as well. The shock's joules join the slice's
     * authorized and spent work, so the reservation, the commit and the episode's ledger all count them.
     *
     * @param shock the wave planned on this slice's revision
     * @return the slice with its strikes
     */
    public ContactDamagePlan withShock(StructuralShock.Result shock) {
        if (!shocks.isEmpty()) {
            throw new IllegalStateException("a slice carries one shock");
        }
        if (shock.strikes().isEmpty()) {
            return this;
        }
        for (StructuralShock.Strike strike : shock.strikes()) {
            if (changes.stream().anyMatch(change -> change.integrity().cell().equals(strike.cell()))) {
                throw new IllegalArgumentException("shock and crush name the same cell");
            }
        }
        long crush = authorized.value() - shockWork();
        return new ContactDamagePlan(slice, revision, changes, shock.strikes(), next, crush, stop, scanned,
                new ContactCrushPlanner.Limits(scanLimit, mutationLimit + shockUnits(shock.strikes())),
                exitedColumns, stoppedColumns, absorption);
    }

    private long fieldWork() {
        return absorption.stream().mapToLong(ContactPolarization.Debit::joules).sum();
    }

    /** Only the remaining material share goes through the material conversion. */
    public Joules materialWork() { return new Joules(spent.value() - fieldWork()); }

    public List<ContactPolarization.Debit> absorption() { return absorption; }

    private long shockWork() {
        return shocks.stream().mapToLong(strike -> strike.work().value()).sum();
    }

    private static int shockUnits(List<StructuralShock.Strike> strikes) {
        return strikes.stream().mapToInt(strike -> 1 + strike.components().size()).sum();
    }

    /** @return the structural shock strikes this slice carries (Issue #679, D3) */
    public List<StructuralShock.Strike> shocks() { return shocks; }

    public int schemaVersion() { return SCHEMA_VERSION; }
    public SliceRef slice() { return slice; }
    public String causeRef() { return slice.causeRef(); }
    public ContactPatch patch() { return next.patch(); }
    public Revision revision() { return revision; }
    public List<Change> changes() { return changes; }
    public Joules authorized() { return authorized; }
    public Joules spent() { return spent; }
    public Joules remaining() { return next.normalWork(); }
    public Joules pending() { return terminal() ? Joules.ZERO : remaining(); }
    public Joules unspentAtStop() { return terminal() ? remaining() : Joules.ZERO; }
    public Joules tangentialRemaining() { return next.tangentialWork(); }
    public Stop stop() { return stop; }
    public int scannedCells() { return scanned; }
    public int scanLimit() { return scanLimit; }
    public int mutationLimit() { return mutationLimit; }
    public int exitedColumns() { return exitedColumns; }
    public int stoppedColumns() { return stoppedColumns; }

    public boolean terminal() {
        return stop == Stop.FRONT_STOPPED || stop == Stop.NO_PROGRESS || stop == Stop.WORK_EXHAUSTED;
    }

    public boolean truncated() {
        return stop == Stop.SCAN_LIMIT || stop == Stop.MUTATION_LIMIT;
    }

    public boolean deferred() {
        return switch (stop) {
            case TICK_LIMIT, NONRESIDENT, STALE_REVISION, WRONG_INCARNATION, CHANGED_PROFILE, PROTECTED,
                    WORK_UNAVAILABLE -> true;
            default -> false;
        };
    }

    public int mutationUnits() {
        return changes.stream().mapToInt(change -> 1 + change.components().size()).sum() + shockUnits(shocks);
    }

    /** Physical cells destroyed this slice, including those that leave a remnant. */
    public List<BlockCell> crushedCells() {
        return changes.stream().filter(change -> change.integrity().destroyed())
                .map(change -> change.integrity().cell()).toList();
    }

    /** Local cells which would change topology. A removed support is only evidence for a future split observation. */
    public List<BlockCell> openedCells() {
        return changes.stream().filter(change -> change.block().orElse(null) instanceof BlockMutation.RemoveBlock)
                .map(change -> change.integrity().cell()).toList();
    }

    public Optional<BlockRegion> affectedRegion() {
        List<BlockCell> cells = new java.util.ArrayList<>(changes.size() + shocks.size());
        changes.forEach(change -> cells.add(change.integrity().cell()));
        shocks.forEach(strike -> cells.add(strike.cell()));
        if (cells.isEmpty()) {
            return Optional.empty();
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : cells) {
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        return Optional.of(BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)));
    }

    /**
     * Adopt only after the matching slice commits and its receipt is accepted, or after a read-only slice finishes.
     * Pass the revision resulting from this plan's own commit. Keep the old cursor if the commit is refused.
     */
    public Optional<ContactCrushPlanner.Cursor> afterCommit(Revision committedRevision, EpisodeRecord settled) {
        if (deferred() || terminal()) {
            return Optional.empty();
        }
        long expectedNext = Math.addExact(slice.slice(), spent.value() == 0 ? 0 : 1);
        var target = patch().target();
        boolean targetIsA = target.equals(settled.a());
        if (!settled.id().equals(slice.episode()) || settled.nextSlice() != expectedNext
                || !targetIsA && settled.b().filter(target::equals).isEmpty() || settled.awaitingSettlement()
                || spent.value() > 0 && settled.slices().stream().noneMatch(old -> old.sequence() == slice.slice()
                && old.state() == EpisodeRecord.SliceState.COMMITTED
                && (targetIsA ? old.consumedA() : old.consumedB()) == spent.value())) {
            throw new IllegalArgumentException("episode has not settled this contact plan");
        }
        boolean structureChanged = changes.stream().anyMatch(change -> change.block().isPresent());
        return Optional.of(next.afterCommit(revision, committedRevision, structureChanged, expectedNext));
    }
}
