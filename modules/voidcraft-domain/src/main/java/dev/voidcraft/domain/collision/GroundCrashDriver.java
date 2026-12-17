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
import dev.voidcraft.model.collision.MechanicalToGameEnergy;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageFault;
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
 * <p>The legacy shield gate can refuse a crash. Hull polarization instead absorbs the covered columns' share
 * inside the contact transaction.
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
         * @return the shield barrier preventing contact, empty when the hull is reachable
         */
        Optional<String> defenseUp(ShipHandle ship);

        /**
         * Issue #672 (C5): the defensive layer that keeps this hull's crush out of a contact with {@code against}
         * (another ship, or empty for terrain). By default the same as {@link #defenseUp(ShipHandle)}; with kinetic
         * shields on, a bubble counts only while it is holding that other hull off, and never against terrain (a
         * bubble does not hold a ship off the ground).
         *
         * @param ship the hull
         * @param against the other ship, empty for terrain
         * @return the layer that keeps the contact off the hull, empty when the hull takes it
         */
        default Optional<String> defenseUp(ShipHandle ship, Optional<ShipHandle> against) {
            return defenseUp(ship);
        }

        /**
         * Issue #670 (C3): whether the server's protection refuses this hull contact damage from this contact, asked
         * before work is split so a protected hull stands as an unyielding front and the responsible hull takes the
         * work. Admission asks the same policy again; this only keeps a refusal from wasting the episode.
         *
         * @param target the hull the damage would be for
         * @param provenance the contact's provenance
         * @return the refusal reason, empty when the damage is allowed
         */
        default Optional<String> protectedFrom(ShipHandle target,
                dev.voidcraft.model.damage.DamageProvenance provenance) {
            return Optional.empty();
        }

        @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
        DamageResult<DamagePlan> admit(ContactDamageRequest request);

        @CalledIn(TickPhase.P8_COMMIT)
        DamageResult<DamageCommit> commit(DamagePlan plan);

        /** Issue #668 (C1): the fault a commit of this staged plan would answer, without committing it. */
        @CalledIn(TickPhase.P8_COMMIT)
        Optional<DamageFault> preflight(DamagePlan plan);

        /** Issue #668 (C1): drop a staged plan the coordinator will not commit. */
        @CalledIn(TickPhase.P8_COMMIT)
        void abandon(DamagePlan plan);
    }

    /**
     * Whether a damage fault refuses a side's share for good (protected, nonresident, gone) or rolls the whole slice
     * back for a later tick (a budget, region or sequence that may clear).
     *
     * @param fault the fault
     * @return the coordinator's verdict
     */
    public static ContactSliceCoordinator.Preflight verdict(Optional<DamageFault> fault) {
        if (fault.isEmpty()) {
            return ContactSliceCoordinator.Preflight.PASS;
        }
        String why = fault.get().code() + fault.get().detail().map(detail -> " " + detail).orElse("");
        return switch (fault.get().code()) {
            case PROTECTED, CROSS_OWNER, SHIP_NOT_LOADED, REGION_NOT_RESIDENT, UNAUTHORIZED_ORIGIN,
                    INTERNAL_INGRESS_FORBIDDEN, INVALID_HIT, STATE_CAPACITY ->
                    ContactSliceCoordinator.Preflight.refuse(why);
            case STALE_SEQUENCE, EPOCH_SUPERSEDED, RATE_LIMITED, BUDGET_DEFERRED, SERVER_BUDGET_DEFERRED,
                    TOPOLOGY_DEFERRED -> ContactSliceCoordinator.Preflight.retry(why);
        };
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

    private TerrainFracture terrain;
    private final Map<EpisodeId, TerrainFracture.Plan> excavation = new LinkedHashMap<>();
    private long excavatedJoules;

    public void useTerrain(TerrainFracture terrain) {
        this.terrain = Objects.requireNonNull(terrain);
    }

    private long hullShare(EpisodeRecord episode, CollisionWitness witness, ContactPatch patch, long available,
            GroundContactColumns.Footprint footprint, long now) {
        var settings = config.get();
        // Several physics steps can arrive together. A measured strike that also cleared
        // in this report shares its opening work with both surfaces. Never start a cut
        // for an old separated contact or for slip after the normal load has gone.
        boolean opening = !patch.scrape() && episode.openedTick() == now && episode.slices().isEmpty();
        if (terrain == null || (episode.separated() && !opening) || settings.calibration().isEmpty()
                || !settings.allows(CollisionGate.TERRAIN_DEFORMATION, episode.id().dimension())) {
            return available;
        }
        var quote = terrain.plan(patch, witness, available, settings.caps().maxCellsPerPatch(), footprint);
        excavation.put(episode.id(), quote);
        return available - quote.joules();
    }

    private CollisionCueBook cues;
    private final ContactEpisodeBook book;
    private final ContactSliceCoordinator coordinator;
    private final Supplier<CollisionConfig> config;
    private final GroundContactColumns columns;
    private final Damage damage;
    private final Map<EpisodeId, ContactCrushPlanner.Cursor> cursors = new LinkedHashMap<>();
    /** A successful edit whose surface index has not published the new revision yet. */
    private final Map<EpisodeId, ContactDamagePlan> awaitingSurface = new LinkedHashMap<>();
    /** Issue #679 (D3): the shock share each episode's first slice still owes, set aside from its crush. */
    private final Map<EpisodeId, StructuralFront> fronts = new LinkedHashMap<>();
    private final Map<EpisodeId, Long> shockShares = new LinkedHashMap<>();
    private long shockStrikes;
    private long shockJoules;
    private final Set<EpisodeId> finished = new HashSet<>();
    /** Issue #676 (C9): the witness step each episode's last scrape wore, so one footprint is never worn twice. */
    private final java.util.Map<EpisodeId, Long> scraped = new java.util.HashMap<>();
    /** Issue #676 (C9): the joules scrapes of each episode have committed, so slide work is spent once. */
    private final java.util.Map<EpisodeId, Long> slideSpent = new java.util.HashMap<>();
    private long scrapes;
    /** Issue #676 (C9): why a finished episode did not start a scrape, for {@code collision stats}. */
    private final java.util.Map<String, Long> scrapeMisses = new java.util.TreeMap<>();
    private final List<Staged> staged = new ArrayList<>();
    private final Deque<Outcome> recent = new ArrayDeque<>();
    private ContactCrushPlanner.Limits limits = SLICE;
    private long committedSlices;
    private long rolledBack;
    private long crushedCells;
    private long committedJoules;
    private String lastRefusal = "none";
    private int nextEpisode;

    public GroundCrashDriver(ContactEpisodeBook book, Supplier<CollisionConfig> config, GroundContactColumns columns,
            Damage damage) {
        this(book, new ContactSliceCoordinator(book, ContactSliceJournal.NONE, ContactSliceCoordinator.Faults.NONE),
                config, columns, damage);
    }

    /**
     * @param book the episode book
     * @param coordinator the slice coordinator every commit goes through (Issue #668)
     * @param config the collision configuration
     * @param columns the footprint measurer
     * @param damage the damage engine's contact ingress
     */
    public GroundCrashDriver(ContactEpisodeBook book, ContactSliceCoordinator coordinator,
            Supplier<CollisionConfig> config, GroundContactColumns columns, Damage damage) {
        this.book = Objects.requireNonNull(book, "book");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator");
        this.config = Objects.requireNonNull(config, "config");
        this.columns = Objects.requireNonNull(columns, "columns");
        this.damage = Objects.requireNonNull(damage, "damage");
    }

    /** Lower the per-slice ceiling before the developer range starts to exercise continuation across commits. */
    public void limitRangeSlice(int mutations) {
        if (mutations < 1 || mutations > SLICE.mutations()) {
            throw new IllegalArgumentException("invalid range mutation ceiling");
        }
        limits = new ContactCrushPlanner.Limits(SLICE.scans(), mutations);
    }

    /** P7: plan, reserve and stage at most {@link #EPISODES_PER_TICK} slices. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolve(TickStamp tick) {
        long now = tick.tick();
        staged.clear();
        excavation.clear();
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
            if (planned < EPISODES_PER_TICK && episode.b().isEmpty() && finished.contains(episode.id())
                    && episode.ledger().pending() > 0 && !episode.awaitingSettlement()
                    && !episode.state().terminal() && episode.state() != EpisodeState.DEFERRED
                    && current.allows(CollisionGate.SCRAPE_DAMAGE, episode.id().dimension())
                    && current.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, episode.id().dimension())) {
                // Issue #676 (C9): the impact's crush is done, and the hull has slid since: wear the footprint it
                // now stands on, one surface layer deep, with the measured sliding work.
                try {
                    if (scrapeStart(episode, tick)) {
                        finished.remove(episode.id());
                    }
                } catch (RuntimeException refused) {
                    lastRefusal = "scrape " + episode.id().text() + " refused: " + refused;
                }
            }
            if (planned >= EPISODES_PER_TICK || episode.b().isPresent() || finished.contains(episode.id())
                    || episode.ledger().pending() <= 0 || episode.awaitingSettlement()
                    || episode.state().terminal() || episode.state() == EpisodeState.DEFERRED
                    || !current.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, episode.id().dimension())) {
                continue;
            }
            planned++;
            nextEpisode = position + 1;
            try {
                plan(episode, current.energy(), tick, now);
            } catch (RuntimeException refused) {
                // One episode's bad geometry or binding ends that episode's crash work, never the server tick.
                lastRefusal = "episode " + episode.id().text() + " refused: " + refused;
                finish(episode.id(), now, "refused: " + refused.getClass().getSimpleName() + " "
                        + refused.getMessage(), 0);
            }
        }
        cursors.keySet().retainAll(open);
        awaitingSurface.keySet().retainAll(open);
        fronts.keySet().retainAll(open);
        finished.retainAll(open);
        scraped.keySet().retainAll(open);
        slideSpent.keySet().retainAll(open);
    }

    /**
     * Issue #676 (C9): binds the slide's newest witness as a surface track and starts a cursor over the pending slide
     * work. Only a witness newer than the last one worn, of this hull on terrain, with measured slip, is used.
     */
    private boolean scrapeStart(EpisodeRecord episode, TickStamp tick) {
        long now = tick.tick();
        var planner = damage.planner();
        var view = damage.view();
        if (planner.isEmpty() || view.isEmpty() || damage.defenseUp(episode.a(), Optional.empty()).isPresent()) {
            return false;
        }
        Optional<CollisionWitness> chosen = book.slideWitness(episode.id())
                .filter(w -> groundSlip(w, episode));
        if (chosen.isEmpty()) {
            return scrapeMiss("no sliding witness");
        }
        CollisionWitness witness = chosen.get();
        long step = witness.bodyA().after().callback();
        if (step <= scraped.getOrDefault(episode.id(), episode.id().firstCallback() - 1)) {
            return scrapeMiss("witness already worn");
        }
        var revision = view.get().revision(episode.a());
        if (!revision.isAvailable()) {
            return scrapeMiss("no hull revision");
        }
        var anchor = view.get().sample(episode.a(), revision.orElseThrow(), witness.bodyA().cell(), tick);
        if (!anchor.isAvailable()) { return scrapeMiss("surface unavailable"); }
        var cell = anchor.orElseThrow();
        if (!cell.surface().occupied() && !cell.material().contact()) {
            scraped.put(episode.id(), step);
            book.lostSlide(episode, slideSpent.getOrDefault(episode.id(), 0L));
            return scrapeMiss("surface removed");
        }
        SlideMeasure slide = SlideMeasure.of(witness);
        var footprint = columns.footprint(witness);
        List<ContactPatch.Column> measured = footprint.columns();
        if (measured.isEmpty()) {
            return scrapeMiss("no measured footprint");
        }
        var caps = config.get().caps();
        List<ContactPatch.Column> surface = new ArrayList<>();
        for (ContactPatch.Column column : measured) {
            if (surface.size() == caps.maxCellsPerPatch()) {
                break;
            }
            surface.add(new ContactPatch.Column(column.exterior(), column.centroid(), column.areaSquareMetres(),
                    Math.min(1.0, column.depthMetres()), column.firstFraction()));
        }
        double area = surface.stream().mapToDouble(ContactPatch.Column::areaSquareMetres).sum();
        // A surface wears when the contact pressure drives its asperities past their shear yield; what it can spend
        // is the friction work the book admitted, never more.
        double pressure = Math.min(MechanicalWorkCeiling.PRESSURE, slide.normalForceNewtons() / area);
        ContactPatch patch;
        try {
            patch = ContactPatch.scrape(episode, episode.a(), witness, pressure, surface, caps);
        } catch (IllegalArgumentException refused) {
            scraped.put(episode.id(), step);
            return scrapeMiss("patch refused");
        }
        // Slide work accumulates across steps until one cell's surface can give; an impact's leftover is never spent.
        long budget = Math.min(episode.ledger().pending(), ImpactBudget.slideAdmitted(episode)
                - slideSpent.getOrDefault(episode.id(), 0L));
        scraped.put(episode.id(), step);
        if (budget <= 0) {
            return scrapeMiss("no slide work since the crush");
        }
        budget = hullShare(episode, witness, patch, budget, footprint, tick.tick());
        cursors.put(episode.id(), planner.get().start(episode, patch, revision.orElseThrow(), new Joules(budget),
                Joules.ZERO));
        scrapes++;
        record(now, episode.id(), "scrape " + surface.size() + " surface cells slip="
                + Math.round(slide.slipSpeed() * 10) / 10.0, budget, 0, 0);
        return true;
    }

    /** Whether a witness is this hull sliding on terrain fast enough to wear (C9). */
    private static boolean groundSlip(CollisionWitness witness, EpisodeRecord episode) {
        return witness.bodyB() instanceof CollisionWitness.Terrain
                && witness.bodyA().before().kinematics().ship().equals(episode.a())
                && SlideMeasure.of(witness).slipSpeed() >= dev.voidcraft.model.collision.ScrapeMath.STATIC_SLIP;
    }

    private boolean scrapeMiss(String why) {
        scrapeMisses.merge(why, 1L, Long::sum);
        return false;
    }

    private void plan(EpisodeRecord episode, MechanicalToGameEnergy energy, TickStamp tick, long now) {
        var planner = damage.planner();
        var view = damage.view();
        if (planner.isEmpty() || view.isEmpty()) {
            lastRefusal = "the damage engine has no contact view";
            return;
        }
        Optional<String> defense = damage.defenseUp(episode.a(), Optional.empty());
        if (defense.isPresent()) {
            lastRefusal = defense.get() + " up: contact blocked";
            book.refusePending(episode.id());
            finish(episode.id(), now, "gated: " + defense.get() + " up", 0);
            return;
        }
        var previous = fronts.get(episode.id());
        if (previous != null && !previous.bound(episode, true)) {
            fronts.remove(episode.id());
            cursors.remove(episode.id());
            awaitingSurface.remove(episode.id());
        }
        ContactDamagePlan acknowledged = awaitingSurface.get(episode.id());
        if (acknowledged != null) {
            var current = view.get().revision(acknowledged.patch().target());
            if (!current.isAvailable()) {
                return;
            }
            var revision = current.orElseThrow();
            if (revision.equals(acknowledged.revision()) && acknowledged.changes().stream()
                    .anyMatch(change -> change.block().isPresent())) {
                return;
            }
            awaitingSurface.remove(episode.id());
            if (revision.equals(acknowledged.revision())) {
                acknowledged.afterCommit(revision, episode).ifPresent(next -> cursors.put(episode.id(), next));
            } else {
                // More than one edit may have arrived. Recheck occlusion from the original local
                // surface with only the committed plan's residual, never the entire episode balance.
                var residual = planner.get().start(episode, acknowledged.patch(), acknowledged.revision(),
                        acknowledged.remaining(), acknowledged.tangentialRemaining());
                cursors.put(episode.id(), planner.get().reconcile(residual, revision));
            }
        }
        ContactCrushPlanner.Cursor cursor = cursors.get(episode.id());
        if (cursor == null) {
            if (!fronts.containsKey(episode.id()) && episode.progress().isPresent()) {
                var saved = episode.progress().get();
                if (saved.a().isEmpty()) {
                    book.finishNormal(episode.id(), saved.allowance());
                    finish(episode.id(), now, "no connected backing", 0);
                    return;
                }
                fronts.put(episode.id(), StructuralFront.restore(episode, true, saved.a().get()));
            }
            var front = fronts.get(episode.id());
            if (front == null) {
                cursor = start(episode, planner.get(), view.get(), tick, now);
            } else {
                long work = ImpactBudget.remaining(episode, front.allowance());
                if (work == 0 || !front.pending()) {
                    finish(episode.id(), now, work == 0 ? "deformation allowance spent" : "no connected backing", 0);
                    return;
                }
                var ready = front.read(view.get(), tick, config.get().caps().maxCellsPerPatch(),
                        (double) work / front.allowance());
                if (ready == null) { return; }
                cursor = planner.get().start(episode, ready.patch(), ready.revision(), new Joules(work), Joules.ZERO);
                cursors.put(episode.id(), cursor);
            }
            if (cursor == null) {
                return;
            }
        }
        // A refused reservation or deferred opening keeps the cursor, never a previous tick's
        // world edits. Prepare those cuts again against resident blocks and current permissions.
        if (!cursor.patch().scrape() && !excavation.containsKey(episode.id())
                && episode.slices().stream().noneMatch(s -> s.state() == EpisodeRecord.SliceState.COMMITTED)
                && terrain != null && config.get().allows(CollisionGate.TERRAIN_DEFORMATION, episode.id().dimension())
                && book.diagnostic(episode.id()).isPresent()) {
            cursor = start(episode, planner.get(), view.get(), tick, now);
            if (cursor == null) { return; }
        }
        ContactDamagePlan plan = planner.get().plan(episode, cursor, limits, tick);
        Long share = shockShares.get(episode.id());
        if (share != null && !plan.deferred()) {
            var crushed = plan.changes().stream().map(change -> change.integrity().cell())
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            plan = plan.withShock(planner.get().shock(plan.patch(), plan.revision(), share, tick, crushed));
        }
        long spent = plan.spent().value();
        if (spent == 0) {
            if (plan.stop() == ContactDamagePlan.Stop.STALE_REVISION) {
                // VS may publish the committed edit one tick later. Measuring a fresh footprint here
                // loses the original patch when its witnessed cell has just been crushed away. Recheck
                // the same local paths against the new surface, retaining only their unspent work.
                var revision = view.get().revision(cursor.patch().target());
                if (revision.isAvailable()) {
                    cursors.put(episode.id(), planner.get().reconcile(cursor, revision.orElseThrow()));
                }
            } else if (plan.truncated() || plan.stop() == ContactDamagePlan.Stop.NONRESIDENT
                    || plan.stop() == ContactDamagePlan.Stop.WORK_UNAVAILABLE) {
                return;
            } else if (plan.terminal() || plan.stop() != ContactDamagePlan.Stop.TICK_LIMIT) {
                var held = fronts.get(episode.id());
                if (held != null && held.stopPage()) {
                    cursors.remove(episode.id());
                    return;
                }
                finish(episode.id(), now, "stopped " + plan.stop(), 0);
            }
            return;
        }
        var active = fronts.get(episode.id());
        if (active != null && !active.fits(plan)) {
            book.overloaded(episode.id());
            fronts.remove(episode.id());
            finish(episode.id(), now, "front checkpoint capacity exceeded", 0);
            return;
        }
        var converted = energy.convert(plan.materialWork(), CollisionLayerKind.MATERIAL);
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
        var terrainPlan = excavation.getOrDefault(episode.id(), TerrainFracture.Plan.NONE);
        var reservation = coordinator.reserve(episode.id(), spent, terrainPlan.joules(), now);
        if (!(reservation instanceof Reserved reserved)) {
            lastRefusal = ((ContactEpisodeBook.ReserveRefused) reservation).reason();
            return;
        }
        if (!reserved.slice().equals(plan.slice())) {
            coordinator.rollBack(reserved.slice(), "slice mismatch", now);
            cursors.remove(episode.id());
            lastRefusal = "the book reserved " + reserved.slice().causeRef() + " for " + plan.causeRef();
            return;
        }
        var request = new ContactDamageRequest(plan, frame.get(), (int) eu,
                ContactDamageRequest.Layer.NOT_CONSULTED, ContactDamageRequest.Layer.NOT_CONSULTED);
        DamageResult<DamagePlan> admitted;
        try {
            admitted = damage.admit(request);
        } catch (RuntimeException refused) {
            coordinator.rollBack(reserved.slice(), "admission threw " + refused, now);
            throw refused;
        }
        if (!admitted.isAvailable()) {
            coordinator.rollBack(reserved.slice(), "admission refused", now);
            retry(episode.id(), cursor);
            lastRefusal = "admission " + admitted.fault().map(Object::toString).orElse("refused");
            record(now, episode.id(), "admission refused", spent, 0, 0);
            return;
        }
        staged.add(new Staged(episode.id(), plan, admitted.orElseThrow(), reserved.slice(), eu,
                grant.calibrationVersion()));
    }

    private ContactCrushPlanner.Cursor start(EpisodeRecord episode, ContactCrushPlanner planner,
            ContactCrushView view, TickStamp tick, long now) {
        var diagnostic = book.diagnostic(episode.id());
        if (diagnostic.isEmpty() || !(diagnostic.get().witness().bodyB() instanceof CollisionWitness.Terrain)) {
            finish(episode.id(), now, "no terrain witness", 0);
            return null;
        }
        CollisionWitness witness = diagnostic.get().witness();
        var footprint = columns.opening(witness, diagnostic.get().terrainWave());
        List<ContactPatch.Column> measured = footprint.columns();
        if (measured.isEmpty()) {
            finish(episode.id(), now, "no measured footprint at " + witness.bodyA().cell() + " point "
                    + witness.point() + " normal " + witness.normal() + " closing "
                    + String.format(java.util.Locale.ROOT, "%.2f", witness.closingSpeed()), 0);
            return null;
        }
        var revision = view.revision(episode.a());
        if (!revision.isAvailable()) {
            return null;
        }
        // The terrain projection can cross a recessed hull at an oblique angle. A lateral
        // neighbour in that plane may be interior, even when the witnessed cell is exterior.
        // Filter independently before apportionment. Never bypass the planner's exposure check.
        var exposed = new ArrayList<ContactPatch.Column>();
        for (var column : measured) {
            var read = view.sample(episode.a(), revision.orElseThrow(), column.exterior(), tick);
            if (!read.isAvailable()) { return null; }
            var data = read.orElseThrow();
            if (data.surface() == dev.voidcraft.domain.surface.SurfaceCellState.EXTERIOR
                    && data.material().contact()) {
                exposed.add(column);
            }
        }
        measured = exposed;
        if (measured.isEmpty()) { return null; }
        double area = measured.stream().mapToDouble(ContactPatch.Column::areaSquareMetres).sum();
        double mass = diagnostic.get().trace().map(trace -> trace.effectiveNormalMassKg())
                .filter(value -> value > 0 && Double.isFinite(value))
                .orElse(witness.bodyA().before().kinematics().mass().massKg());
        double pressure = Math.min(MechanicalWorkCeiling.PRESSURE,
                mass * witness.closingSpeed() / GroundContactColumns.STEP_SECONDS / area);
        var caps = config.get().caps();
        var kept = measured.size() > caps.maxCellsPerPatch() ? measured.subList(0, caps.maxCellsPerPatch()) : measured;
        // Bind to the episode patch this witness is (the opening witness names its first patch; a later one may name
        // another). A witness that names none of them is not believed: the episode is finished, never the tick.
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
            finish(episode.id(), now, "witness names no episode patch", 0);
            return null;
        }
        ContactPatch patch;
        try {
            patch = ContactPatch.capture(episode, ordinal, episode.a(), witness, pressure, kept, caps);
        } catch (IllegalArgumentException refused) {
            finish(episode.id(), now, "patch refused: " + refused.getMessage(), 0);
            return null;
        }
        // Issue #679 (D3): once per pulse, before the crush is planned, a share of the work is set aside for structural
        // shock, so crush plus shock never exceeds what the episode holds.
        var budget = ImpactBudget.measure(diagnostic.get());
        long pending = budget.remaining(episode);
        fronts.put(episode.id(), new StructuralFront(patch, mass * witness.closingSpeed()
                / GroundContactColumns.STEP_SECONDS, budget.principal(episode)));
        book.checkpoint(episode.id(), new CrushProgress(budget.principal(episode),
                StructuralFront.save(fronts.get(episode.id())), Optional.empty()));
        long share = shockShare(episode, pending);
        if (share > 0) {
            shockShares.put(episode.id(), share);
        }
        long hull = hullShare(episode, witness, patch, pending - share, footprint, now);
        var cursor = planner.start(episode, patch, revision.orElseThrow(), new Joules(hull), Joules.ZERO);
        cursors.put(episode.id(), cursor);
        return cursor;
    }

    /**
     * Issue #683 (E1): where committed slices are offered as presentation cues; null shows nothing.
     *
     * @param book the cue book
     */
    public void cues(CollisionCueBook book) {
        this.cues = book;
    }

    /** P8: commit every staged slice through the coordinator and settle it in the book. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commit(TickStamp tick) {
        long now = tick.tick();
        for (Staged slice : staged) {
            long spent = slice.contact().spent().value();
            var cuts = excavation.getOrDefault(slice.episode(), TerrainFracture.Plan.NONE);
            var result = coordinator.settle(slice.slice(), List.of(side(slice)), now, () -> {
                var current = config.get();
                var dimension = slice.episode().dimension();
                if (!current.allows(CollisionGate.SHIP_TERRAIN_DAMAGE, dimension)
                        || !current.allows(CollisionGate.TERRAIN_DEFORMATION, dimension)) { return 0L; }
                return cuts.commit();
            });
            switch (result.outcome()) {
                case COMMITTED -> {
                    int cells = slice.contact().crushedCells().size();
                    committedSlices++;
                    committedJoules += result.consumedA();
                    excavatedJoules += result.consumedB();
                    crushedCells += cells;
                    record(now, slice.episode(), "committed " + result.detail(), result.consumedA(),
                            slice.damage().energy().incoming(), cells);
                    if (slice.contact().patch().scrape()) {
                        slideSpent.merge(slice.episode(), result.consumedA() + cuts.joules(), Long::sum);
                    }
                    if (cues != null) {
                        cues.committed(slice.contact(), result.consumedA(), now, CollisionCue.Against.GROUND);
                    }
                    report(slice.contact(), result.consumedA(), now);
                    if (!slice.contact().shocks().isEmpty()) {
                        shockStrikes += slice.contact().shocks().size();
                        shockJoules += slice.contact().shocks().stream().mapToLong(st -> st.work().value()).sum();
                        recordShock(now, slice);
                    }
                    shockShares.remove(slice.episode());
                    adopt(slice);
                }
                case ROLLED_BACK -> {
                    retry(slice.episode(), cursors.get(slice.episode()));
                    rolledBack++;
                    lastRefusal = result.detail();
                    record(now, slice.episode(), "rolled back", spent, 0, 0);
                }
                case REFUSED -> {
                    lastRefusal = result.detail();
                    finish(slice.episode(), now, "refused: " + result.detail(), spent);
                }
            }
        }
        staged.clear();
        excavation.clear();
    }

    private ContactSliceCoordinator.Side side(Staged slice) {
        return new ContactSliceCoordinator.Side() {
            @Override
            public dev.voidcraft.model.ship.ShipKey ship() {
                return slice.slice().episode().a();
            }

            @Override
            public long joules() {
                return slice.contact().spent().value();
            }

            @Override
            public long eu() {
                return slice.damage().energy().incoming();
            }

            @Override
            public int calibration() {
                return slice.calibration();
            }

            @Override
            public ContactSliceCoordinator.Preflight preflight() {
                return verdict(damage.preflight(slice.damage()));
            }

            @Override
            public Optional<CrushProgress> continuationAfterCommit() {
                var front = fronts.get(slice.episode());
                if (front == null) { return Optional.empty(); }
                front.committed(slice.contact());
                return Optional.of(new CrushProgress(front.allowance(), StructuralFront.save(front),
                        Optional.empty()));
            }

            @Override
            public Optional<String> commit() {
                var committed = damage.commit(slice.damage());
                return committed.isAvailable() ? Optional.empty()
                        : Optional.of(committed.fault().map(Object::toString).orElse("refused"));
            }

            @Override
            public void abandon() {
                damage.abandon(slice.damage());
            }
        };
    }

    private void adopt(Staged slice) {
        var record = book.snapshot().open().stream().filter(open -> open.id().equals(slice.episode())).findFirst();
        cursors.remove(slice.episode());
        var front = fronts.get(slice.episode());
        if (front != null && record.isPresent()) {
            book.checkpoint(slice.episode(), new CrushProgress(front.allowance(), StructuralFront.save(front),
                    Optional.empty()));
            return;
        }
        if (record.isEmpty() || slice.contact().terminal()) {
            finished.add(slice.episode());
            return;
        }
        var revision = damage.view().flatMap(view -> view.revision(slice.contact().patch().target()).value());
        if (revision.isPresent()) {
            try {
                var next = slice.contact().afterCommit(revision.get(), record.get());
                if (next.isPresent()) {
                    cursors.put(slice.episode(), next.get());
                    return;
                }
            } catch (IllegalArgumentException mismatch) {
                // The next P7 must re-read the publication before advancing this committed patch.
            }
        }
        awaitingSurface.put(slice.episode(), slice.contact());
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

    private long shockShare(EpisodeRecord episode, long pending) {
        CollisionConfig current = config.get();
        if (!current.allows(CollisionGate.STRUCTURAL_SHOCK, episode.id().dimension())
                || current.caps().shockPermille() <= 0
                || episode.slices().stream().anyMatch(old -> old.state() == EpisodeRecord.SliceState.COMMITTED)) {
            return 0;
        }
        // At most JOULES_CEILING (1e15) times SHOCK_CEILING (250): no overflow.
        return pending * current.caps().shockPermille() / 1000;
    }

    /** Issue #679 (D3): one outcome line a struck component, for {@code inspect collision} and the range judge. */
    private void recordShock(long now, Staged slice) {
        for (StructuralShock.Strike strike : slice.contact().shocks()) {
            String keys = strike.components().stream()
                    .map(hit -> hit.key().value() + ":" + hit.healthBefore().current() + "->"
                            + hit.healthAfter().current())
                    .collect(java.util.stream.Collectors.joining(","));
            record(now, slice.episode(), "shock " + strike.integrity().type() + " at " + strike.cell() + " distance="
                    + strike.distance() + " components=" + keys, strike.work().value(), 0, 0);
        }
    }

    private void finish(EpisodeId id, long now, String why, long joules) {
        shockShares.remove(id);
        var front = fronts.remove(id);
        if (front != null) { book.finishNormal(id, front.allowance()); }
        cursors.remove(id);
        finished.add(id);
        record(now, id, why, joules, 0, 0);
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

    /** @return the coordinator every slice goes through */
    public ContactSliceCoordinator coordinator() {
        return coordinator;
    }

    /** @return one line for {@code collision stats} */
    public String describe() {
        return "ground crash #651: committed=" + committedSlices + " joules=" + committedJoules + " cells="
                + crushedCells + " rolledBack=" + rolledBack + " cursors=" + cursors.size() + " scrapes=" + scrapes
                + " shocks=" + shockStrikes + " shockJoules=" + shockJoules + " scrapeMisses=" + scrapeMisses
                + " terrainJ=" + excavatedJoules + " lastRefusal=" + lastRefusal;
    }

    /** The highest pressure a column is loaded with: twice the strongest yield the profiles can name. */
    private static final class MechanicalWorkCeiling {
        static final double PRESSURE = 2.0 * dev.voidcraft.model.collision.MechanicalMaterialProfile.MAX_YIELD_PA;
    }
}
