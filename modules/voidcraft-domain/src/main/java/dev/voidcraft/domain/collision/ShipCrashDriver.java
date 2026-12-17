package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.ContactEpisodeBook.Reserved;
import dev.voidcraft.domain.collision.ContactEpisodeBook.SliceRef;
import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.CollisionLayerKind;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.CrushProgress;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalMaterialProfile;
import dev.voidcraft.model.collision.MechanicalToGameEnergy;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Issue #669 (C2): ship-against-ship crush, both hulls in one slice. For each open two-ship episode with pending work:
 *
 * <ol>
 *   <li>P7: measure each hull's columns against the other's resident cells ({@link ShipContactColumns}), bind one
 *   patch on each hull, read the crush front each presents ({@link ContactCrushPlanner#front}) and divide the
 *   episode's remaining work between them on each wave ({@link CoupledCrushFront#split}); then each tick
 *   preview one bounded slice on each hull, reserve both shares under one sequence through the slice coordinator
 *   (Issue #668) and stage both with the damage engine's contact ingress;</li>
 *   <li>P8: settle the slice through the coordinator: each side commits at most once, a side whose commit is refused
 *   keeps its hull and the other's damage stands, and a slice neither side committed returns to pending.</li>
 * </ol>
 *
 * <p>Nothing here reads a ship's name, class or block count: a hull's share follows from what is in front of it. A
 * shield can bar contact. Local polarization absorbs work on each hull after the split, before material yields,
 * so a ram never reaches a hull through a defence. Nothing is applied without {@link CollisionGate#SHIP_SHIP_DAMAGE},
 * the dimension's switch and a configured calibration.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipCrashDriver {
    /** At most this many episodes are planned in one tick. */
    public static final int EPISODES_PER_TICK = 4;
    /** How many layers of each front the split reads. */
    public static final int FRONT_DEPTH = 8;
    private static final int RECENT = 32;
    private static final ContactCrushPlanner.Limits SLICE = GroundCrashDriver.SLICE;

    /** What one tick did. */
    public record Outcome(long tick, EpisodeId episode, String what, long joulesA, long joulesB, int cellsA,
            int cellsB) {
        @Override
        public String toString() {
            return "tick=" + tick + " episode=" + episode.text() + " " + what + " joulesA=" + joulesA + " joulesB="
                    + joulesB + " cellsA=" + cellsA + " cellsB=" + cellsB;
        }
    }

    private record Part(boolean sideA, ContactDamagePlan contact, DamagePlan damage, long eu, int calibration) { }

    private record Staged(EpisodeId episode, SliceRef slice, List<Part> parts) { }

    private CollisionCueBook cues;
    private final ContactEpisodeBook book;
    private final ContactSliceCoordinator coordinator;
    private final Supplier<CollisionConfig> config;
    private final ShipContactColumns columns;
    private final GroundCrashDriver.Damage damage;
    private final Map<EpisodeId, ContactCrushPlanner.Cursor> cursorsA = new HashMap<>();
    private final Map<EpisodeId, ContactCrushPlanner.Cursor> cursorsB = new HashMap<>();
    private final Map<EpisodeId, CoupledCrushFront.Split> splits = new HashMap<>();
    private record Fronts(StructuralFront a, StructuralFront b, long allowance) { }
    private final Map<EpisodeId, Fronts> fronts = new HashMap<>();
    private final Set<EpisodeId> finished = new HashSet<>();
    /** Issue #676 (C9): the last witness step each episode was scraped at. */
    private final Map<EpisodeId, Long> scraped = new HashMap<>();
    /** Slide work spent by committed scrapes on both hulls. */
    private final Map<EpisodeId, Long> slideSpent = new HashMap<>();
    private long scrapes;
    /** Issue #676 (C9): why a finished episode did not start a scrape, for {@code collision stats}. */
    private final Map<String, Long> scrapeMisses = new java.util.TreeMap<>();
    private final List<Staged> staged = new ArrayList<>();
    private final Deque<Outcome> recent = new ArrayDeque<>();
    private long committedSlices;
    private long rolledBack;
    private long joulesA;
    private long joulesB;
    private long cellsA;
    private long cellsB;
    private String lastRefusal = "none";
    private int nextEpisode;

    /**
     * @param book the episode book
     * @param coordinator the slice coordinator both sides commit through
     * @param config the collision configuration
     * @param columns the two-hull footprint measurer
     * @param damage the damage engine's contact ingress, shared with the ground driver
     */
    public ShipCrashDriver(ContactEpisodeBook book, ContactSliceCoordinator coordinator,
            Supplier<CollisionConfig> config, ShipContactColumns columns, GroundCrashDriver.Damage damage) {
        this.book = Objects.requireNonNull(book, "book");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator");
        this.config = Objects.requireNonNull(config, "config");
        this.columns = Objects.requireNonNull(columns, "columns");
        this.damage = Objects.requireNonNull(damage, "damage");
    }

    /** P7: plan, reserve and stage at most {@link #EPISODES_PER_TICK} two-sided slices. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolve(TickStamp tick) {
        long now = tick.tick();
        staged.clear();
        Set<EpisodeId> open = new HashSet<>();
        CollisionConfig current = config.get();
        int planned = 0;
        // Continue after the last attempted episode. A nonresident page must not monopolize P7.
        var records = book.snapshot().open();
        int start = records.size() <= EPISODES_PER_TICK ? 0 : nextEpisode % records.size();
        for (int index = 0; index < records.size(); index++) {
            int position = (start + index) % records.size();
            var episode = records.get(position);
            open.add(episode.id());
            if (planned < EPISODES_PER_TICK && episode.b().isPresent() && finished.contains(episode.id())
                    && episode.ledger().pending() > 0 && !episode.awaitingSettlement()
                    && !episode.state().terminal() && episode.state() != EpisodeState.DEFERRED
                    && current.allows(CollisionGate.SCRAPE_DAMAGE, episode.id().dimension())
                    && current.allows(CollisionGate.SHIP_SHIP_DAMAGE, episode.id().dimension())) {
                // Issue #676 (C9): the impact's crush is done and the hulls have slid along each other since: wear
                // both surfaces, one layer deep, with the measured sliding work shared by their shear strength.
                try {
                    if (scrapeStart(episode, tick, now)) {
                        finished.remove(episode.id());
                    }
                } catch (RuntimeException refused) {
                    lastRefusal = "scrape " + episode.id().text() + " refused: " + refused;
                }
            }
            if (planned >= EPISODES_PER_TICK || episode.b().isEmpty() || finished.contains(episode.id())
                    || episode.ledger().pending() <= 0 || episode.awaitingSettlement()
                    || episode.state().terminal() || episode.state() == EpisodeState.DEFERRED
                    || !current.allows(CollisionGate.SHIP_SHIP_DAMAGE, episode.id().dimension())) {
                continue;
            }
            planned++;
            nextEpisode = position + 1;
            try {
                plan(episode, current.energy(), tick, now);
            } catch (RuntimeException refused) {
                lastRefusal = "episode " + episode.id().text() + " refused: " + refused;
                finish(episode.id(), now, "refused: " + refused.getClass().getSimpleName() + " "
                        + refused.getMessage());
            }
        }
        cursorsA.keySet().retainAll(open);
        cursorsB.keySet().retainAll(open);
        splits.keySet().retainAll(open);
        fronts.keySet().retainAll(open);
        finished.retainAll(open);
        scraped.keySet().retainAll(open);
        slideSpent.keySet().retainAll(open);
    }

    /**
     * Issue #676 (C9): binds the pair's newest witness as a surface track on each hull and starts a cursor on each
     * over its share of the slide work admitted since the impact's crush finished. A protected hull is rigid: the
     * other takes the whole share (C3).
     */
    private boolean scrapeStart(EpisodeRecord episode, TickStamp tick, long now) {
        var planner = damage.planner();
        var view = damage.view();
        ShipHandle a = episode.a();
        ShipHandle b = episode.b().orElseThrow();
        if (planner.isEmpty() || view.isEmpty() || damage.defenseUp(a, Optional.of(b)).isPresent()
                || damage.defenseUp(b, Optional.of(a)).isPresent()) {
            return false;
        }
        Optional<CollisionWitness> chosen = book.slideWitness(episode.id())
                .filter(w -> pairSlip(w, a, b));
        if (chosen.isEmpty()) {
            return scrapeMiss("no sliding witness");
        }
        CollisionWitness witness = chosen.get();
        EpisodeId id = episode.id();
        long step = witness.bodyA().after().callback();
        if (step <= scraped.getOrDefault(id, id.firstCallback() - 1)) {
            return scrapeMiss("witness already worn");
        }
        var revA = view.get().revision(a);
        var revB = view.get().revision(b);
        if (!revA.isAvailable() || !revB.isAvailable()) { return scrapeMiss("no hull revision"); }
        var anchorA = view.get().sample(a, revA.orElseThrow(), witness.bodyA().cell(), tick);
        var anchorB = view.get().sample(b, revB.orElseThrow(),
                ((CollisionWitness.Body) witness.bodyB()).cell(), tick);
        if (!anchorA.isAvailable() || !anchorB.isAvailable()) { return scrapeMiss("surface unavailable"); }
        scraped.put(id, step);
        if (gone(anchorA.orElseThrow()) && gone(anchorB.orElseThrow())) {
            book.lostSlide(episode, slideSpent.getOrDefault(id, 0L));
            return scrapeMiss("both surfaces removed");
        }
        SlideMeasure slide = SlideMeasure.of(witness);
        long budget = Math.min(episode.ledger().pending(), ImpactBudget.slideAdmitted(episode)
                - slideSpent.getOrDefault(id, 0L));
        if (budget <= 0) {
            return scrapeMiss("no slide work left");
        }
        var caps = config.get().caps();
        Optional<Patched> trackA = track(episode, witness, true, slide, caps);
        Optional<Patched> trackB = track(episode, witness, false, slide, caps);
        if (trackA.isEmpty() && trackB.isEmpty()) {
            long spent = slideSpent.getOrDefault(id, 0L);
            if (gone(anchorA.orElseThrow()) || gone(anchorB.orElseThrow())) {
                book.lostSlide(episode, spent);
                return scrapeMiss("contact surface removed");
            }
            if (episode.separated()) {
                book.refuseSeparatedSlide(episode, spent);
            } else {
                // An unmeasurable track has not been worn. Recheck it after publication or separation.
                scraped.remove(id);
            }
            return scrapeMiss("no surface track");
        }
        if (trackA.isPresent() && damage.protectedFrom(a, DamageProvenance.collision(trackA.get().patch.source()))
                .isPresent()) {
            trackA = Optional.empty();
        }
        if (trackB.isPresent() && damage.protectedFrom(b, DamageProvenance.collision(trackB.get().patch.source()))
                .isPresent()) {
            trackB = Optional.empty();
        }
        var profileA = trackA.flatMap(p -> planner.get().surface(p.patch, p.revision, tick)).orElse(null);
        var profileB = trackB.flatMap(p -> planner.get().surface(p.patch, p.revision, tick)).orElse(null);
        long[] share = dev.voidcraft.model.collision.ScrapeMath.share(budget, profileA, profileB);
        if (share[0] > 0 && profileA != null) {
            cursorsA.put(id, planner.get().start(episode, trackA.get().patch, trackA.get().revision,
                    new Joules(share[0]), Joules.ZERO));
        }
        if (share[1] > 0 && profileB != null) {
            cursorsB.put(id, planner.get().start(episode, trackB.get().patch, trackB.get().revision,
                    new Joules(share[1]), Joules.ZERO));
        }
        if (!cursorsA.containsKey(id) && !cursorsB.containsKey(id)) {
            return scrapeMiss(trackA.isEmpty() && trackB.isEmpty() ? "no surface track"
                    : profileA == null && profileB == null ? "no surface profile" : "no share");
        }
        splits.put(id, new CoupledCrushFront.Split(share[0], share[1], budget - share[0] - share[1],
                "scrape"));
        scrapes++;
        record(now, id, "scrape slip=" + Math.round(slide.slipSpeed() * 10) / 10.0, share[0], share[1], 0, 0);
        return true;
    }

    /** Whether a witness is this pair sliding along each other fast enough to wear (C9). */
    private static boolean pairSlip(CollisionWitness witness, ShipHandle a, ShipHandle b) {
        return witness.bodyB() instanceof CollisionWitness.Body other
                && witness.bodyA().before().kinematics().ship().equals(a)
                && other.before().kinematics().ship().equals(b)
                && SlideMeasure.of(witness).slipSpeed() >= dev.voidcraft.model.collision.ScrapeMath.STATIC_SLIP;
    }

    private static boolean gone(ContactCrushView.Cell cell) {
        return !cell.surface().occupied() && !cell.material().contact();
    }

    private boolean scrapeMiss(String why) {
        scrapeMisses.merge(why, 1L, Long::sum);
        return false;
    }

    /** One hull's surface track: the measured columns, one layer deep, under the slide's own contact pressure. */
    private Optional<Patched> track(EpisodeRecord episode, CollisionWitness witness, boolean targetIsA,
            SlideMeasure slide, dev.voidcraft.model.collision.CollisionCaps caps) {
        List<ContactPatch.Column> measured = columns.measure(witness, targetIsA);
        if (measured.isEmpty()) {
            return Optional.empty();
        }
        List<ContactPatch.Column> surface = new ArrayList<>();
        for (ContactPatch.Column column : measured) {
            if (surface.size() == caps.maxCellsPerPatch()) {
                break;
            }
            surface.add(new ContactPatch.Column(column.exterior(), column.centroid(), column.areaSquareMetres(),
                    Math.min(1.0, column.depthMetres()), column.firstFraction()));
        }
        ShipHandle target = targetIsA ? episode.a() : episode.b().orElseThrow();
        var view = damage.view();
        if (view.isEmpty()) {
            return Optional.empty();
        }
        var revision = view.get().revision(target);
        if (!revision.isAvailable()) {
            return Optional.empty();
        }
        double area = surface.stream().mapToDouble(ContactPatch.Column::areaSquareMetres).sum();
        double pressure = Math.min(2.0 * MechanicalMaterialProfile.MAX_YIELD_PA, slide.normalForceNewtons() / area);
        try {
            return Optional.of(new Patched(ContactPatch.scrape(episode, target, witness, pressure, surface, caps),
                    revision.orElseThrow()));
        } catch (IllegalArgumentException refused) {
            return Optional.empty();
        }
    }

    private void plan(EpisodeRecord episode, MechanicalToGameEnergy energy, TickStamp tick, long now) {
        var planner = damage.planner();
        var view = damage.view();
        if (planner.isEmpty() || view.isEmpty()) {
            lastRefusal = "the damage engine has no contact view";
            return;
        }
        ShipHandle a = episode.a();
        ShipHandle b = episode.b().orElseThrow();
        Optional<String> defense = damage.defenseUp(a, Optional.of(b)).map(layer -> "A " + layer)
                .or(() -> damage.defenseUp(b, Optional.of(a)).map(layer -> "B " + layer));
        // The barrier determines whether an incoming body ever loads the hull. After a
        // committed normal slice it cannot intercept the same pulse inside the material.
        // Only the checkpoint's original allowance can continue. New scrapes check their
        // own barrier, and protection and local polarization still apply per damage plan.
        boolean transmitted = episode.progress().isPresent() && episode.ledger().consumed() > 0;
        if (defense.isPresent() && !transmitted) {
            lastRefusal = defense.get() + " up: contact blocked";
            book.refusePending(episode.id());
            finish(episode.id(), now, "gated: " + defense.get() + " up");
            return;
        }
        EpisodeId id = episode.id();
        var previous = fronts.get(id);
        if (previous != null && (previous.a != null && !previous.a.bound(episode, true)
                || previous.b != null && !previous.b.bound(episode, false))) {
            restart(id);
            fronts.remove(id);
        }
        if (!splits.containsKey(id) && !start(episode, planner.get(), view.get(), tick, now)) {
            return;
        }
        ContactCrushPlanner.Cursor cursorA = cursorsA.get(id);
        ContactCrushPlanner.Cursor cursorB = cursorsB.get(id);
        ContactDamagePlan planA = cursorA == null ? null : planner.get().plan(episode, cursorA, SLICE, tick);
        ContactDamagePlan planB = cursorB == null ? null : planner.get().plan(episode, cursorB, SLICE, tick);
        if (stale(planA) || stale(planB)) {
            // A hull changed under its cursor: bind both again from the work still pending.
            restart(id);
            return;
        }
        if (waiting(planA) || waiting(planB)) { return; }
        planA = settleIdle(id, planA, cursorsA);
        planB = settleIdle(id, planB, cursorsB);
        if (planA == null && planB == null) {
            if (!cursorsA.containsKey(id) && !cursorsB.containsKey(id)) {
                stopPages(id, now, "both fronts stopped");
            }
            return;
        }
        var active = fronts.get(id);
        if (active != null && (active.a != null && !active.a.fits(planA)
                || active.b != null && !active.b.fits(planB))) {
            book.overloaded(id);
            fronts.remove(id);
            finish(id, now, "front checkpoint capacity exceeded");
            return;
        }
        List<Part> parts = new ArrayList<>();
        for (ContactDamagePlan plan : new ContactDamagePlan[] {planA, planB}) {
            if (plan == null) {
                continue;
            }
            var converted = energy.convert(plan.materialWork(), CollisionLayerKind.MATERIAL);
            if (!(converted instanceof MechanicalToGameEnergy.Converted grant)) {
                lastRefusal = ((MechanicalToGameEnergy.Refused) converted).reason();
                return;
            }
            parts.add(new Part(plan == planA, plan, null, Math.min(grant.eu(), MaterialProfile.MAX_ENERGY),
                    grant.calibrationVersion()));
        }
        long toA = planA == null ? 0 : planA.spent().value();
        long toB = planB == null ? 0 : planB.spent().value();
        var reservation = coordinator.reserve(id, toA, toB, now);
        if (!(reservation instanceof Reserved reserved)) {
            lastRefusal = ((ContactEpisodeBook.ReserveRefused) reservation).reason();
            return;
        }
        for (Part part : parts) {
            if (!reserved.slice().equals(part.contact().slice())) {
                coordinator.rollBack(reserved.slice(), "slice mismatch", now);
                restart(id);
                lastRefusal = "the book reserved " + reserved.slice().causeRef() + " for "
                        + part.contact().causeRef();
                return;
            }
        }
        List<Part> admitted = new ArrayList<>();
        for (Part part : parts) {
            ShipHandle target = part.sideA() ? a : b;
            Optional<Long> frame = damage.frameVersion(target);
            DamageResult<DamagePlan> result = null;
            String why = "no bound frame for " + target;
            if (frame.isPresent()) {
                try {
                    result = damage.admit(new ContactDamageRequest(part.contact(), frame.get(), (int) part.eu(),
                            ContactDamageRequest.Layer.NOT_CONSULTED, ContactDamageRequest.Layer.NOT_CONSULTED));
                    why = "admission " + result.fault().map(Object::toString).orElse("refused");
                } catch (RuntimeException threw) {
                    abandon(admitted);
                    coordinator.rollBack(reserved.slice(), "admission threw " + threw, now);
                    throw threw;
                }
            }
            if (result == null || !result.isAvailable()) {
                abandon(admitted);
                coordinator.rollBack(reserved.slice(), why, now);
                retry(id);
                lastRefusal = why;
                record(now, id, "admission refused", toA, toB, 0, 0);
                return;
            }
            admitted.add(new Part(part.sideA(), part.contact(), result.orElseThrow(), part.eu(),
                    part.calibration()));
        }
        staged.add(new Staged(id, reserved.slice(), List.copyOf(admitted)));
    }

    private void abandon(List<Part> admitted) {
        for (Part part : admitted) {
            damage.abandon(part.damage());
        }
    }

    private static boolean waiting(ContactDamagePlan plan) {
        return plan != null && (plan.truncated() && plan.spent().value() == 0
                || plan.stop() == ContactDamagePlan.Stop.NONRESIDENT
                || plan.stop() == ContactDamagePlan.Stop.WORK_UNAVAILABLE);
    }

    private static boolean stale(ContactDamagePlan plan) {
        return plan != null && plan.spent().value() == 0 && plan.stop() == ContactDamagePlan.Stop.STALE_REVISION;
    }

    /** A side that spends nothing this tick is left out; one that has stopped for good loses its cursor. */
    private static ContactDamagePlan settleIdle(EpisodeId id, ContactDamagePlan plan,
            Map<EpisodeId, ContactCrushPlanner.Cursor> cursors) {
        if (plan == null || plan.spent().value() > 0) {
            return plan;
        }
        if (plan.terminal() || plan.stop() != ContactDamagePlan.Stop.TICK_LIMIT) {
            cursors.remove(id);
        }
        return null;
    }

    private boolean start(EpisodeRecord episode, ContactCrushPlanner planner, ContactCrushView view, TickStamp tick,
            long now) {
        EpisodeId id = episode.id();
        if (!fronts.containsKey(id) && episode.progress().isPresent()) {
            var saved = episode.progress().get();
            fronts.put(id, new Fronts(saved.a().map(s -> StructuralFront.restore(episode, true, s)).orElse(null),
                    saved.b().map(s -> StructuralFront.restore(episode, false, s)).orElse(null), saved.allowance()));
        }
        Fronts next = fronts.get(id);
        if (next != null) {
            long work = ImpactBudget.remaining(episode, next.allowance);
            if (work == 0) {
                finish(id, now, "deformation allowance spent");
                return false;
            }
            double fraction = (double) work / next.allowance;
            int cap = config.get().caps().maxCellsPerPatch();
            var a = advance(next.a, view, tick, cap, fraction);
            var b = advance(next.b, view, tick, cap, fraction);
            if (a.isEmpty() && next.a != null && next.a.pending()
                    || b.isEmpty() && next.b != null && next.b.pending()) {
                return false;
            }
            // An initially protected side is rigid. A previously loaded side with no material
            // left in its path is an exit, never a new anvil for the unspent contact work.
            if (a.isEmpty() && next.a != null || b.isEmpty() && next.b != null || a.isEmpty() && b.isEmpty()) {
                finish(id, now, "no connected backing");
                return false;
            }
            double pressure = Math.min(a.map(p -> p.patch.pressurePa()).orElse(Double.MAX_VALUE),
                    b.map(p -> p.patch.pressurePa()).orElse(Double.MAX_VALUE));
            return split(episode, planner, tick, now, a, b, pressure, work);
        }
        var diagnostic = book.diagnostic(id);
        if (diagnostic.isEmpty() || !(diagnostic.get().witness().bodyB() instanceof CollisionWitness.Body)) {
            finish(id, now, "no ship witness");
            return false;
        }
        CollisionWitness witness = diagnostic.get().witness();
        int ordinal = -1;
        for (int i = 0; i < episode.patches().size(); i++) {
            var anchor = episode.patches().get(i);
            if (anchor.cellA().equals(witness.bodyA().cell()) && anchor.world().equals(witness.point())
                    && anchor.normal().equals(witness.normal())) {
                ordinal = i;
                break;
            }
        }
        if (ordinal < 0) {
            finish(id, now, "witness names no episode patch");
            return false;
        }
        final int patchOrdinal = ordinal;
        var caps = config.get().caps();
        Optional<Bound> sideA = bind(episode, ordinal, witness, true, view, caps);
        Optional<Bound> sideB = bind(episode, ordinal, witness, false, view, caps);
        if (sideA.isEmpty() && sideB.isEmpty()) {
            finish(id, now, "no measured footprint on either hull");
            return false;
        }
        // The impact force is common to both hulls: effective normal mass times closing speed over one step.
        double mass = diagnostic.get().trace().map(trace -> trace.effectiveNormalMassKg())
                .filter(value -> value > 0 && Double.isFinite(value))
                .orElseGet(() -> reduced(witness.bodyA().before().kinematics().mass().massKg(),
                        ((CollisionWitness.Body) witness.bodyB()).before().kinematics().mass().massKg()));
        double force = mass * witness.closingSpeed() / GroundContactColumns.STEP_SECONDS;
        double areaA = sideA.map(bound -> bound.area).orElse(0.0);
        double areaB = sideB.map(bound -> bound.area).orElse(0.0);
        double interfaceArea = Math.max(areaA, areaB);
        double ceiling = 2.0 * MechanicalMaterialProfile.MAX_YIELD_PA;
        double contact = Math.min(ceiling, force / interfaceArea);
        Optional<Patched> patchedA = sideA.flatMap(side -> patch(episode, patchOrdinal, witness, side, tick,
                Math.min(ceiling, force / side.area), caps));
        Optional<Patched> patchedB = sideB.flatMap(side -> patch(episode, patchOrdinal, witness, side, tick,
                Math.min(ceiling, force / side.area), caps));
        if (sideA.isPresent() && patchedA.isEmpty() || sideB.isPresent() && patchedB.isEmpty()) {
            return false;
        }
        // Issue #670 (C3): a hull the server protects from this contact stands as an unyielding front, so the hull
        // responsible for the contact takes the work; with both protected, nothing is crushed.
        Optional<String> shieldedA = patchedA.flatMap(p -> damage.protectedFrom(p.patch.target(),
                DamageProvenance.collision(p.patch.source())));
        Optional<String> shieldedB = patchedB.flatMap(p -> damage.protectedFrom(p.patch.target(),
                DamageProvenance.collision(p.patch.source())));
        if (shieldedA.isPresent() || shieldedB.isPresent()) {
            record(now, id, "protected A=" + shieldedA.orElse("-") + " B=" + shieldedB.orElse("-"), 0, 0, 0, 0);
        }
        if (shieldedA.isPresent()) {
            patchedA = Optional.empty();
        }
        if (shieldedB.isPresent()) {
            patchedB = Optional.empty();
        }
        if (patchedA.isEmpty() && patchedB.isEmpty() && (shieldedA.isPresent() || shieldedB.isPresent())) {
            book.refusePending(id);
            finish(id, now, "protected: neither hull may be crushed");
            return false;
        }
        var budget = ImpactBudget.measure(diagnostic.get());
        long work = budget.remaining(episode);
        record(now, id, "response loss=" + budget.loss() + " slide=" + budget.slide()
                + " normal=" + work, 0, 0, 0, 0);
        if (work == 0) {
            book.finishNormal(id, budget.principal(episode));
            finish(id, now, "recoverable response");
            return false;
        }
        long allowance = budget.principal(episode);
        fronts.put(id, new Fronts(patchedA.map(p -> new StructuralFront(p.patch, force, allowance)).orElse(null),
                patchedB.map(p -> new StructuralFront(p.patch, force, allowance)).orElse(null), allowance));
        checkpoint(id, fronts.get(id));
        return split(episode, planner, tick, now, patchedA, patchedB, contact, work);
    }

    private void checkpoint(EpisodeId id, Fronts active) {
        book.checkpoint(id, new CrushProgress(active.allowance, StructuralFront.save(active.a),
                StructuralFront.save(active.b)));
    }

    private static Optional<Patched> advance(StructuralFront front, ContactCrushView view, TickStamp tick,
            int cap, double fraction) {
        if (front == null || !front.pending()) { return Optional.empty(); }
        var ready = front.read(view, tick, cap, fraction);
        return ready == null ? Optional.empty() : Optional.of(new Patched(ready.patch(), ready.revision()));
    }

    private boolean split(EpisodeRecord episode, ContactCrushPlanner planner, TickStamp tick, long now,
            Optional<Patched> patchedA, Optional<Patched> patchedB, double contact, long pending) {
        var id = episode.id();
        // A hull with no measurable footprint presents an unyielding front: the other takes the work.
        List<CoupledCrushFront.Layer> rigid = List.of(new CoupledCrushFront.Layer(Long.MAX_VALUE, Long.MAX_VALUE));
        var frontA = patchedA.map(p -> planner.front(p.patch, p.revision, tick, FRONT_DEPTH)).orElse(rigid);
        var frontB = patchedB.map(p -> planner.front(p.patch, p.revision, tick, FRONT_DEPTH)).orElse(rigid);
        // A present but unreadable side is not evidence of an infinitely rigid hull.
        if (frontA.isEmpty() || frontB.isEmpty()) { return false; }
        CoupledCrushFront.Split split = CoupledCrushFront.split(frontA, frontB, pending, contact);
        splits.put(id, split);
        if (split.toA() > 0 && patchedA.isPresent()) {
            cursorsA.put(id, planner.start(episode, patchedA.get().patch, patchedA.get().revision,
                    new Joules(split.toA()), Joules.ZERO));
        }
        if (split.toB() > 0 && patchedB.isPresent()) {
            cursorsB.put(id, planner.start(episode, patchedB.get().patch, patchedB.get().revision,
                    new Joules(split.toB()), Joules.ZERO));
        }
        record(now, id, "split " + split.why().replace("passed through", "page exhausted")
                + " retained=" + split.retained() + " pressure="
                + Math.round(contact), split.toA(), split.toB(), 0, 0);
        if (!cursorsA.containsKey(id) && !cursorsB.containsKey(id)) {
            stopPages(id, now, "no front yields: " + split.why());
            return false;
        }
        return true;
    }

    private record Bound(List<ContactPatch.Column> columns, ShipHandle target, double area) { }

    private record Patched(ContactPatch patch, ContactCrushView.Revision revision) { }

    private Optional<Bound> bind(EpisodeRecord episode, int ordinal, CollisionWitness witness, boolean targetIsA,
            ContactCrushView view, dev.voidcraft.model.collision.CollisionCaps caps) {
        List<ContactPatch.Column> measured = columns.measure(witness, targetIsA);
        if (measured.isEmpty()) {
            return Optional.empty();
        }
        var kept = measured.size() > caps.maxCellsPerPatch() ? measured.subList(0, caps.maxCellsPerPatch())
                : measured;
        ShipHandle target = targetIsA ? episode.a() : episode.b().orElseThrow();
        double area = kept.stream().mapToDouble(ContactPatch.Column::areaSquareMetres).sum();
        return area > 0 ? Optional.of(new Bound(kept, target, area)) : Optional.empty();
    }

    private Optional<Patched> patch(EpisodeRecord episode, int ordinal, CollisionWitness witness, Bound bound,
            TickStamp tick, double pressure, dev.voidcraft.model.collision.CollisionCaps caps) {
        var view = damage.view();
        if (view.isEmpty()) {
            return Optional.empty();
        }
        var revision = view.get().revision(bound.target);
        if (!revision.isAvailable()) {
            return Optional.empty();
        }
        // The projected neighbourhood can include buried cells on a stepped hull. They bear
        // only after the exterior opens. Quoting them here invalidates the entire first page
        // when the planner rechecks its exterior precondition.
        var exposed = new ArrayList<ContactPatch.Column>();
        for (var column : bound.columns) {
            var read = view.get().sample(bound.target, revision.orElseThrow(), column.exterior(), tick);
            if (!read.isAvailable()) { return Optional.empty(); }
            if (read.orElseThrow().surface() == dev.voidcraft.domain.surface.SurfaceCellState.EXTERIOR) {
                exposed.add(column);
            }
        }
        if (exposed.isEmpty()) { return Optional.empty(); }
        try {
            return Optional.of(new Patched(ContactPatch.capture(episode, ordinal, bound.target, witness, pressure,
                    exposed, caps), revision.orElseThrow()));
        } catch (IllegalArgumentException refused) {
            lastRefusal = "patch on " + bound.target + " refused: " + refused.getMessage();
            return Optional.empty();
        }
    }

    private static double reduced(double a, double b) {
        if (!(a > 0) || !(b > 0)) {
            return Math.max(0, Math.max(a, b));
        }
        return a * b / (a + b);
    }

    /** P8: settle every staged two-sided slice through the coordinator. */
    /**
     * Issue #683 (E1): where committed slices are offered as presentation cues; null shows nothing.
     *
     * @param book the cue book
     */
    public void cues(CollisionCueBook book) {
        this.cues = book;
    }

    @CalledIn(TickPhase.P8_COMMIT)
    public void commit(TickStamp tick) {
        long now = tick.tick();
        for (Staged slice : staged) {
            List<ContactSliceCoordinator.Side> sides = new ArrayList<>();
            for (Part part : slice.parts()) {
                sides.add(side(slice, part));
            }
            var result = coordinator.settle(slice.slice(), sides, now);
            switch (result.outcome()) {
                case COMMITTED -> {
                    committedSlices++;
                    joulesA += result.consumedA();
                    joulesB += result.consumedB();
                    int crushedA = 0;
                    int crushedB = 0;
                    for (Part part : slice.parts()) {
                        ShipKey ship = ship(slice.episode(), part.sideA());
                        if (result.committed().contains(ship)) {
                            int cells = part.contact().crushedCells().size();
                            if (part.sideA()) {
                                crushedA = cells;
                            } else {
                                crushedB = cells;
                            }
                        }
                    }
                    cellsA += crushedA;
                    cellsB += crushedB;
                    if (slice.parts().stream().anyMatch(part -> part.contact().patch().scrape())) {
                        slideSpent.merge(slice.episode(), result.consumedA() + result.consumedB(), Long::sum);
                    }
                    record(now, slice.episode(), "committed " + result.detail(), result.consumedA(),
                            result.consumedB(), crushedA, crushedB);
                    for (Part part : slice.parts()) {
                        if (result.committed().contains(ship(slice.episode(), part.sideA()))) {
                            long joules = part.sideA() ? result.consumedA() : result.consumedB();
                            if (cues != null) {
                                cues.committed(part.contact(), joules, now, CollisionCue.Against.SHIP);
                            }
                            report(part.contact(), joules, now);
                        }
                    }
                    adopt(slice, result);
                }
                case ROLLED_BACK -> {
                    retry(slice.episode());
                    rolledBack++;
                    lastRefusal = result.detail();
                    record(now, slice.episode(), "rolled back", 0, 0, 0, 0);
                }
                case REFUSED -> {
                    lastRefusal = result.detail();
                    finish(slice.episode(), now, "refused: " + result.detail());
                }
            }
        }
        staged.clear();
    }

    private static ShipKey ship(EpisodeId id, boolean sideA) {
        return sideA ? id.a() : id.b().orElseThrow();
    }

    private ContactSliceCoordinator.Side side(Staged slice, Part part) {
        return new ContactSliceCoordinator.Side() {
            @Override
            public ShipKey ship() {
                return ShipCrashDriver.ship(slice.episode(), part.sideA());
            }

            @Override
            public long joules() {
                return part.contact().spent().value();
            }

            @Override
            public long eu() {
                return part.damage().energy().incoming();
            }

            @Override
            public int calibration() {
                return part.calibration();
            }

            @Override
            public ContactSliceCoordinator.Preflight preflight() {
                return GroundCrashDriver.verdict(damage.preflight(part.damage()));
            }

            @Override
            public Optional<CrushProgress> continuationAfterCommit() {
                var active = fronts.get(slice.episode());
                if (active == null) { return Optional.empty(); }
                (part.sideA() ? active.a : active.b).committed(part.contact());
                return Optional.of(new CrushProgress(active.allowance, StructuralFront.save(active.a),
                        StructuralFront.save(active.b)));
            }

            @Override
            public Optional<String> commit() {
                var committed = damage.commit(part.damage());
                return committed.isAvailable() ? Optional.empty()
                        : Optional.of(committed.fault().map(Object::toString).orElse("refused"));
            }

            @Override
            public void abandon() {
                damage.abandon(part.damage());
            }
        };
    }

    private void adopt(Staged slice, ContactSliceCoordinator.Result result) {
        EpisodeId id = slice.episode();
        Fronts active = fronts.get(id);
        if (active != null) {
            restart(id);
            var a = active.a;
            var b = active.b;
            for (Part part : slice.parts()) {
                if (result.committed().contains(ship(id, part.sideA()))) { continue; }
                if (part.sideA()) {
                    a = null;
                } else {
                    b = null;
                }
            }
            var updated = new Fronts(a, b, active.allowance);
            fronts.put(id, updated);
            checkpoint(id, updated);
            return;
        }
        var record = book.snapshot().open().stream().filter(open -> open.id().equals(id)).findFirst();
        var view = damage.view();
        var planner = damage.planner();
        if (record.isEmpty() || view.isEmpty() || planner.isEmpty()) {
            cursorsA.remove(id);
            cursorsB.remove(id);
            return;
        }
        for (boolean sideA : new boolean[] {true, false}) {
            var cursors = sideA ? cursorsA : cursorsB;
            var cursor = cursors.get(id);
            if (cursor == null) {
                continue;
            }
            Optional<Part> part = slice.parts().stream().filter(p -> p.sideA() == sideA).findFirst();
            try {
                if (part.isEmpty()) {
                    cursors.put(id, planner.get().resequence(cursor, record.get()));
                } else if (!result.committed().contains(ship(id, sideA))) {
                    // This hull's share was refused for good (protected, unloaded): its front is done.
                    cursors.remove(id);
                } else {
                    var revision = view.get().revision(part.get().contact().patch().target());
                    if (!revision.isAvailable()) {
                        cursors.remove(id);
                        continue;
                    }
                    var next = part.get().contact().afterCommit(revision.orElseThrow(), record.get());
                    if (next.isPresent()) {
                        cursors.put(id, next.get());
                    } else {
                        cursors.remove(id);
                    }
                }
            } catch (IllegalArgumentException unsettled) {
                cursors.remove(id);
            }
        }
        if (!cursorsA.containsKey(id) && !cursorsB.containsKey(id)) {
            markFinished(id);
        }
    }

    private void stopPages(EpisodeId id, long now, String why) {
        var active = fronts.get(id);
        if (active != null) {
            boolean moreA = active.a != null && active.a.stopPage();
            boolean moreB = active.b != null && active.b.stopPage();
            if (moreA || moreB) {
                restart(id);
                checkpoint(id, active);
                return;
            }
        }
        finish(id, now, why);
    }

    private void markFinished(EpisodeId id) {
        finished.add(id);
        var active = fronts.remove(id);
        if (active != null) { book.finishNormal(id, active.allowance); }
        splits.remove(id);
    }

    private void retry(EpisodeId id) {
        var record = book.snapshot().open().stream().filter(open -> open.id().equals(id)).findFirst();
        var planner = damage.planner();
        for (var cursors : List.of(cursorsA, cursorsB)) {
            var cursor = cursors.get(id);
            if (cursor == null) {
                continue;
            }
            if (record.isEmpty() || planner.isEmpty()) {
                cursors.remove(id);
                continue;
            }
            try {
                cursors.put(id, planner.get().retryAfterRollback(cursor, record.get()));
            } catch (IllegalArgumentException stale) {
                cursors.remove(id);
            }
        }
    }

    private void restart(EpisodeId id) {
        cursorsA.remove(id);
        cursorsB.remove(id);
        splits.remove(id);
    }

    private void finish(EpisodeId id, long now, String why) {
        restart(id);
        markFinished(id);
        record(now, id, why, 0, 0, 0, 0);
    }

    private java.util.function.Consumer<ImpactReport> impacts = report -> { };

    /**
     * Issue #685 (E3): each hull's share of every committed slice, as the words its Helm is answered with.
     *
     * @param impacts the observer; must not throw
     */
    public void useImpacts(java.util.function.Consumer<ImpactReport> impacts) {
        this.impacts = Objects.requireNonNull(impacts, "impacts");
    }

    private void report(ContactDamagePlan contact, long joules, long now) {
        ImpactReport.of(contact, joules, now).ifPresent(report -> {
            try {
                impacts.accept(report);
            } catch (RuntimeException ignored) {
                // A report is presentation; it never changes an outcome.
            }
        });
    }

    private java.util.function.Consumer<Outcome> auditor = outcome -> { };

    /**
     * Issue #670 (C3): every outcome (split, protection, commit, refusal) is also handed here, for the server's
     * {@code voidcraft/collision} audit log.
     *
     * @param auditor the observer; must not throw
     */
    public void useAuditor(java.util.function.Consumer<Outcome> auditor) {
        this.auditor = Objects.requireNonNull(auditor, "auditor");
    }

    private void record(long now, EpisodeId id, String what, long a, long b, int crushedA, int crushedB) {
        Outcome outcome = new Outcome(now, id, what, a, b, crushedA, crushedB);
        recent.addLast(outcome);
        try {
            auditor.accept(outcome);
        } catch (RuntimeException ignored) {
            // The audit is a log line; it never changes an outcome.
        }
        while (recent.size() > RECENT) {
            recent.removeFirst();
        }
    }

    /** @return the last outcomes, oldest first */
    public List<Outcome> recent() {
        return List.copyOf(recent);
    }

    /** @return the split each open episode was bound with */
    public Optional<CoupledCrushFront.Split> split(EpisodeId id) {
        return Optional.ofNullable(splits.get(id));
    }

    /** @return one line for {@code collision stats} */
    public String describe() {
        return "ship crash #669: committed=" + committedSlices + " joulesA=" + joulesA + " joulesB=" + joulesB
                + " cellsA=" + cellsA + " cellsB=" + cellsB + " rolledBack=" + rolledBack + " cursors="
                + (cursorsA.size() + cursorsB.size()) + " scrapes=" + scrapes + " scrapeMisses=" + scrapeMisses
                + " lastRefusal=" + lastRefusal;
    }
}
