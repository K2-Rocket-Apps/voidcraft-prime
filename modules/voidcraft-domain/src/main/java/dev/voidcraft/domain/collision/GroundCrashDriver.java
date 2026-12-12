package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.ContactEpisodeBook.Receipt;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Reserved;
import dev.voidcraft.domain.collision.ContactEpisodeBook.SliceRef;
import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.CollisionLayerKind;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalToGameEnergy;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Issue #651 (B4): the first live ground-crash damage. One server-authored path, in order:
 *
 * <ol>
 *   <li>P7: for each open ship-against-terrain episode with pending work, measure its footprint from resident shapes
 *   ({@link GroundContactColumns}), bind the patch, preview one bounded crush slice, convert the slice's joules to
 *   EU through the one calibration ({@link MechanicalToGameEnergy}), reserve exactly the slice's work in the book
 *   and stage it with the damage engine's contact ingress;</li>
 *   <li>P8: commit the staged plan and acknowledge the slice with what it consumed; a refused commit rolls the slice
 *   back so its work returns to pending for the next tick.</li>
 * </ol>
 *
 * <p>A hull whose shield faces or hull polarization are up takes no ground-crash damage at all: the contact would
 * have to pass that layer, and shield-against-body (#672) and polarization under impact (#674) are later slices. The
 * request therefore always names both layers {@code NOT_CONSULTED}, truthfully, because nothing reaches them.
 *
 * <p>Nothing here applies damage without {@link CollisionGate#SHIP_TERRAIN_DAMAGE}, the dimension's switch and a
 * configured calibration: a refused conversion plans nothing and reserves nothing. The pressure each column is loaded
 * with is the measured impact force (effective normal mass times closing speed over one physics step) spread over the
 * measured footprint, so a heavier or faster hull crushes more and a broad keel spreads the same blow thinner.
 */
@CalledOn(ThreadRole.GAME)
public final class GroundCrashDriver {
    /** At most this many episodes are planned in one tick. */
    public static final int EPISODES_PER_TICK = 4;
    /** One slice's scan and mutation room, inside the damage budgets. */
    public static final ContactCrushPlanner.Limits SLICE = new ContactCrushPlanner.Limits(
            Math.min(256, DamageConfig.SCAN_CEILING),
            Math.min(64, DamageBudget.forTier(DamageTier.M).maxSinglePlan()));
    private static final int RECENT = 32;

    /** The damage engine's contact ingress and the resident view its planner reads. */
    public interface Damage {
        Optional<ContactCrushPlanner> planner();

        Optional<ContactCrushView> view();

        Optional<Long> frameVersion(ShipHandle ship);

        /**
         * @param ship the crashed hull
         * @return the defensive layer that is up (a charged shield face, hull polarization), empty for bare hull
         */
        Optional<String> defenseUp(ShipHandle ship);

        @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
        DamageResult<DamagePlan> admit(ContactDamageRequest request);

        @CalledIn(TickPhase.P8_COMMIT)
        DamageResult<DamageCommit> commit(DamagePlan plan);
    }

    /** What one tick did, for {@code inspect collision} and the range's judge. */
    public record Outcome(long tick, EpisodeId episode, String what, long joules, long eu, int cells) {
        @Override
        public String toString() {
            return "tick=" + tick + " episode=" + episode.text() + " " + what + " joules=" + joules + " eu=" + eu
                    + " cells=" + cells;
        }
    }

    private record Staged(EpisodeId episode, ContactDamagePlan contact, DamagePlan damage, SliceRef slice, long eu,
            int calibration) { }

    private final ContactEpisodeBook book;
    private final Supplier<CollisionConfig> config;
    private final GroundContactColumns columns;
    private final Damage damage;
    private final Map<EpisodeId, ContactCrushPlanner.Cursor> cursors = new LinkedHashMap<>();
    private final Set<EpisodeId> finished = new HashSet<>();
    private final List<Staged> staged = new ArrayList<>();
    private final Deque<Outcome> recent = new ArrayDeque<>();
    private long committedSlices;
    private long rolledBack;
    private long crushedCells;
    private long committedJoules;
    private String lastRefusal = "none";

    public GroundCrashDriver(ContactEpisodeBook book, Supplier<CollisionConfig> config, GroundContactColumns columns,
            Damage damage) {
        this.book = Objects.requireNonNull(book, "book");
        this.config = Objects.requireNonNull(config, "config");
        this.columns = Objects.requireNonNull(columns, "columns");
        this.damage = Objects.requireNonNull(damage, "damage");
    }

    /** P7: plan, reserve and stage at most {@link #EPISODES_PER_TICK} slices. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolve(TickStamp tick) {
        long now = tick.tick();
        staged.clear();
        Set<EpisodeId> open = new HashSet<>();
        CollisionConfig current = config.get();
        int planned = 0;
        for (EpisodeRecord episode : book.snapshot().open()) {
            open.add(episode.id());
            if (planned >= EPISODES_PER_TICK || episode.b().isPresent() || finished.contains(episode.id())
                    || episode.ledger().pending() <= 0 || episode.awaitingSettlement()
                    || episode.state().terminal() || episode.state() == EpisodeState.DEFERRED
                    || !current.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, episode.id().dimension())) {
                continue;
            }
            planned++;
            plan(episode, current.energy(), tick, now);
        }
        cursors.keySet().retainAll(open);
        finished.retainAll(open);
    }

    private void plan(EpisodeRecord episode, MechanicalToGameEnergy energy, TickStamp tick, long now) {
        var planner = damage.planner();
        var view = damage.view();
        if (planner.isEmpty() || view.isEmpty()) {
            lastRefusal = "the damage engine has no contact view";
            return;
        }
        Optional<String> defense = damage.defenseUp(episode.a());
        if (defense.isPresent()) {
            // Shield-against-body (#672) and polarization under impact (#674) are later slices. Until they land, a
            // crash into a raised defense deals nothing rather than reaching the hull through it.
            lastRefusal = defense.get() + " up: contact through it is #672/#674";
            finish(episode.id(), now, "gated: " + defense.get() + " up", 0);
            return;
        }
        ContactCrushPlanner.Cursor cursor = cursors.get(episode.id());
        if (cursor == null) {
            cursor = start(episode, planner.get(), view.get(), now);
            if (cursor == null) {
                return;
            }
        }
        ContactDamagePlan plan = planner.get().plan(episode, cursor, SLICE, tick);
        long spent = plan.spent().value();
        if (spent == 0) {
            if (plan.stop() == ContactDamagePlan.Stop.STALE_REVISION) {
                cursors.remove(episode.id());
            } else if (plan.terminal() || plan.stop() != ContactDamagePlan.Stop.TICK_LIMIT) {
                finish(episode.id(), now, "stopped " + plan.stop(), 0);
            }
            return;
        }
        var converted = energy.convert(plan.spent(), CollisionLayerKind.MATERIAL);
        if (!(converted instanceof MechanicalToGameEnergy.Converted grant)) {
            lastRefusal = ((MechanicalToGameEnergy.Refused) converted).reason();
            return;
        }
        long eu = Math.min(grant.eu(), MaterialProfile.MAX_ENERGY);
        Optional<Long> frame = damage.frameVersion(episode.a());
        if (frame.isEmpty()) {
            lastRefusal = "no bound frame for " + episode.a();
            return;
        }
        var reservation = book.reserve(episode.id(), spent, 0, now);
        if (!(reservation instanceof Reserved reserved)) {
            lastRefusal = ((ContactEpisodeBook.ReserveRefused) reservation).reason();
            return;
        }
        if (!reserved.slice().equals(plan.slice())) {
            book.acknowledge(rolledBack(reserved.slice()), now);
            cursors.remove(episode.id());
            lastRefusal = "the book reserved " + reserved.slice().causeRef() + " for " + plan.causeRef();
            return;
        }
        var request = new ContactDamageRequest(plan, frame.get(), (int) eu,
                ContactDamageRequest.Layer.NOT_CONSULTED, ContactDamageRequest.Layer.NOT_CONSULTED);
        var admitted = damage.admit(request);
        if (!admitted.isAvailable()) {
            book.acknowledge(rolledBack(reserved.slice()), now);
            retry(episode.id(), cursor);
            lastRefusal = "admission " + admitted.fault().map(Object::toString).orElse("refused");
            record(now, episode.id(), "admission refused", spent, 0, 0);
            return;
        }
        staged.add(new Staged(episode.id(), plan, admitted.orElseThrow(), reserved.slice(), eu,
                grant.calibrationVersion()));
    }

    private ContactCrushPlanner.Cursor start(EpisodeRecord episode, ContactCrushPlanner planner,
            ContactCrushView view, long now) {
        var diagnostic = book.diagnostic(episode.id());
        if (diagnostic.isEmpty() || !(diagnostic.get().witness().bodyB() instanceof CollisionWitness.Terrain)) {
            finish(episode.id(), now, "no terrain witness", 0);
            return null;
        }
        CollisionWitness witness = diagnostic.get().witness();
        List<ContactPatch.Column> measured = columns.measure(witness);
        if (measured.isEmpty()) {
            finish(episode.id(), now, "no measured footprint", 0);
            return null;
        }
        var revision = view.revision(episode.a());
        if (!revision.isAvailable()) {
            return null;
        }
        double area = measured.stream().mapToDouble(ContactPatch.Column::areaSquareMetres).sum();
        double mass = diagnostic.get().trace().map(trace -> trace.effectiveNormalMassKg())
                .filter(value -> value > 0 && Double.isFinite(value))
                .orElse(witness.bodyA().before().kinematics().mass().massKg());
        double pressure = Math.min(MechanicalWorkCeiling.PRESSURE,
                mass * witness.closingSpeed() / GroundContactColumns.STEP_SECONDS / area);
        var caps = config.get().caps();
        var kept = measured.size() > caps.maxCellsPerPatch() ? measured.subList(0, caps.maxCellsPerPatch()) : measured;
        var patch = ContactPatch.capture(episode, 0, episode.a(), witness, pressure, kept, caps);
        var cursor = planner.start(episode, patch, revision.orElseThrow(), new Joules(episode.ledger().pending()),
                Joules.ZERO);
        cursors.put(episode.id(), cursor);
        return cursor;
    }

    /** P8: commit every staged slice and settle it in the book. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commit(TickStamp tick) {
        long now = tick.tick();
        for (Staged slice : staged) {
            var committed = damage.commit(slice.damage());
            long spent = slice.contact().spent().value();
            if (!committed.isAvailable()) {
                book.acknowledge(rolledBack(slice.slice()), now);
                retry(slice.episode(), cursors.get(slice.episode()));
                rolledBack++;
                lastRefusal = "commit " + committed.fault().map(Object::toString).orElse("refused");
                record(now, slice.episode(), "rolled back", spent, 0, 0);
                continue;
            }
            var ack = book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.COMMITTED, spent, 0, 0, slice.eu(),
                    0, slice.calibration()), now);
            int cells = slice.contact().crushedCells().size();
            committedSlices++;
            committedJoules += spent;
            crushedCells += cells;
            record(now, slice.episode(), "committed " + ack.outcome(), spent, slice.eu(), cells);
            adopt(slice);
        }
        staged.clear();
    }

    private void adopt(Staged slice) {
        var record = book.snapshot().open().stream().filter(open -> open.id().equals(slice.episode())).findFirst();
        var view = damage.view();
        if (record.isEmpty() || view.isEmpty()) {
            cursors.remove(slice.episode());
            return;
        }
        var revision = view.get().revision(slice.contact().patch().target());
        if (!revision.isAvailable()) {
            cursors.remove(slice.episode());
            return;
        }
        try {
            var next = slice.contact().afterCommit(revision.orElseThrow(), record.get());
            if (next.isPresent()) {
                cursors.put(slice.episode(), next.get());
            } else {
                cursors.remove(slice.episode());
                finished.add(slice.episode());
            }
        } catch (IllegalArgumentException unsettled) {
            cursors.remove(slice.episode());
        }
    }

    private void retry(EpisodeId id, ContactCrushPlanner.Cursor cursor) {
        var record = book.snapshot().open().stream().filter(open -> open.id().equals(id)).findFirst();
        var planner = damage.planner();
        if (cursor == null || record.isEmpty() || planner.isEmpty()) {
            cursors.remove(id);
            return;
        }
        try {
            cursors.put(id, planner.get().retryAfterRollback(cursor, record.get()));
        } catch (IllegalArgumentException stale) {
            cursors.remove(id);
        }
    }

    private void finish(EpisodeId id, long now, String why, long joules) {
        cursors.remove(id);
        finished.add(id);
        record(now, id, why, joules, 0, 0);
    }

    private static Receipt rolledBack(SliceRef slice) {
        return new Receipt(slice, Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0);
    }

    private void record(long now, EpisodeId id, String what, long joules, long eu, int cells) {
        recent.addLast(new Outcome(now, id, what, joules, eu, cells));
        while (recent.size() > RECENT) {
            recent.removeFirst();
        }
    }

    /** @return the last outcomes, oldest first */
    public List<Outcome> recent() {
        return List.copyOf(recent);
    }

    /** @return one line for {@code collision stats} */
    public String describe() {
        return "ground crash #651: committed=" + committedSlices + " joules=" + committedJoules + " cells="
                + crushedCells + " rolledBack=" + rolledBack + " cursors=" + cursors.size() + " lastRefusal="
                + lastRefusal;
    }

    /** The highest pressure a column is loaded with: twice the strongest yield the profiles can name. */
    private static final class MechanicalWorkCeiling {
        static final double PRESSURE = 2.0 * dev.voidcraft.model.collision.MechanicalMaterialProfile.MAX_YIELD_PA;
    }
}
