package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObservationGeometry;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.RelationSource;
import dev.voidcraft.domain.sensor.SensorWorldView;
import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.ShipTruthContributor;
import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ScanReturn;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorGeometry;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Where a decoy stops being server bookkeeping and becomes something a crew believes.
 *
 * <p>A decoy launcher spends power, heat and a cooldown to put a {@link SpoofProjection} into a
 * seat's belief. Until this existed, nothing read those projections, so the whole subsystem was a
 * bounded, counter-detected, carefully expiring store that moved nobody's opinion of anything.
 *
 * <p><b>A decoy travels the ordinary contact path, and that is the design.</b> It is not a section
 * of its own on the wire, not a flag, not a parallel list. It goes through {@link
 * KnowledgeLedger#observe}, the same ingress a real sensor return uses, wearing a reserved
 * {@code ShipKey} from {@link dev.voidcraft.model.ewar.DecoyIdentity}. The ledger mints its token
 * from the same per-observer counter, ages it with the same decay policy, evicts it with the same
 * value comparator, and both projectors narrow it with the same disclosure matrix. There is no
 * branch anywhere downstream that could be found and read the wrong way, because there is no
 * branch: to every consumer this is a contact.
 *
 * <p>A section naming the decoys would tell the observer which of their contacts are fake, which is
 * the one answer the subsystem exists to withhold. That is why the merge has to happen here, at the
 * ingress, rather than anywhere further down.
 *
 * <p><b>Expiry is the absence of a merge.</b> Nothing deletes a decoy contact. When a projection
 * stops being active this simply stops re-observing it, and the contact goes stale, then lost, then
 * dropped, on exactly the clock a real contact does when the hull behind it moves out of range. A
 * decoy that vanished the instant it expired would be a decoy you could recognise by how it left.
 *
 * <p><b>Everything a crew is shown about a decoy is computed the way a real return's is.</b> The
 * depth and the disclosed confidence come from {@code ScanProgression.tierFor} against the
 * observer's own suite and how long they have held it; the believed fields come from {@link
 * TruthReduction} over a truth synthesised from the projection. Nothing here is a constant of the
 * decoy's own. An earlier revision pinned the confidence to a tuning value, and an adversarial
 * review separated every decoy in a plot from every real contact with one integer comparison on a
 * field already on the wire, because no honest contact can report that number.
 *
 * <p>The same reasoning rules out a hand-assembled field list, which could disagree with what a
 * real contact at that tier carries, and any disagreement is a tell.
 */
@CalledOn(ThreadRole.GAME)
public final class DecoyContactMerge {

    /** The sweep's own threshold for calling a target under way, so a decoy reports it the same. */
    private static final double UNDER_WAY_METRES_PER_SECOND = 0.5;

    private final SpoofProjectionStore store;
    private final KnowledgeLedger ledger;
    private final SensorWorldView world;
    private final Function<ShipKey, Optional<SensorCapability>> suites;
    private final ScanThresholds thresholds;
    private final RelationSource relations;
    private List<ShipTruthContributor> imitated = List.of();

    /**
     * @param store the bounded projections a decoy launcher has placed
     * @param ledger the per-observer knowledge a decoy is merged into
     * @param world how an observer's hull is located, for the range and bearing a decoy reports
     * @param suites the observer's own sensor envelope, which decides how deep a decoy can be read
     * @param thresholds the configured scan floors, shared with the real sweep
     */
    public DecoyContactMerge(
            SpoofProjectionStore store,
            KnowledgeLedger ledger,
            SensorWorldView world,
            Function<ShipKey, Optional<SensorCapability>> suites,
            ScanThresholds thresholds) {
        this(store, ledger, world, suites, thresholds, RelationSource.NONE);
    }

    /**
     * @param store the bounded projections a decoy launcher has placed
     * @param ledger the per-observer knowledge a decoy is merged into
     * @param world how an observer's hull is located, for the range and bearing a decoy reports
     * @param suites the observer's own sensor envelope, which decides how deep a decoy can be read
     * @param thresholds the configured scan floors, shared with the real sweep
     * @param relations the same relation source the sweep asks, which a decoy is read through as
     *     its launcher (Issue #224)
     */
    public DecoyContactMerge(
            SpoofProjectionStore store,
            KnowledgeLedger ledger,
            SensorWorldView world,
            Function<ShipKey, Optional<SensorCapability>> suites,
            ScanThresholds thresholds,
            RelationSource relations) {
        this.store = Objects.requireNonNull(store, "store");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.world = Objects.requireNonNull(world, "world");
        this.suites = Objects.requireNonNull(suites, "suites");
        this.thresholds = Objects.requireNonNull(thresholds, "thresholds");
        this.relations = Objects.requireNonNull(relations, "relations");
    }

    /**
     * The facts a decoy copies from its launcher (ADR-0134): each contributor here describes the launcher, and what it
     * says is written into the decoy's truth. Production passes the hull silhouette contributor, so a decoy carries the
     * silhouette field every classified hull carries, and its shape is its launcher's. Empty by default.
     *
     * <p>Not every contributor of the sweep's assembler is here: a classified decoy still carries none of the
     * component, shield or combat-status fields a real hull does, a set of tells that predates this and is tracked as
     * #220's decoy work. Adding the silhouette here keeps it from becoming one more.
     *
     * @param contributors what a decoy imitates
     */
    public void imitate(List<ShipTruthContributor> contributors) {
        this.imitated = List.copyOf(Objects.requireNonNull(contributors, "contributors"));
    }

    /**
     * Merges every live projection into the belief of the seat that holds it.
     *
     * <p>Runs after the sweep, so a decoy is observed against the same tick's knowledge, and after
     * sharing, so a decoy is never a candidate to be shared before the share pass has run. Work is
     * bounded by the projections actually held, which the store caps per emitter and per observer.
     *
     * @param now the current tick
     * @return how many projections were merged
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public int merge(TickStamp now) {
        Objects.requireNonNull(now, "now");
        int merged = 0;
        for (ObserverKnowledge knowledge : ledger.all()) {
            List<SpoofProjection> projections = store.of(knowledge.context().id());
            if (projections.isEmpty()) {
                continue;
            }
            Optional<ShipFrame> frame = world.frameOf(knowledge.context().ship());
            if (frame.isEmpty()) {
                // A seat whose hull is not addressable this tick has no origin to measure a range
                // from. Skipping leaves the contact to age, which is what a real return does when
                // the observing ship is between frames.
                continue;
            }
            Optional<SensorCapability> suite = suites.apply(knowledge.context().ship());
            if (suite.isEmpty()) {
                // A hull with no working sensors reads nothing at all, decoy or otherwise.
                continue;
            }
            // The observing hull's world position; see SensorSweep for why not the model origin.
            WorldPoint anchor = frame.orElseThrow().worldAnchor();
            for (SpoofProjection projection : projections) {
                if (!projection.activeAt(now)) {
                    // Not removed, merely not renewed. See the class note on expiry.
                    continue;
                }
                if (observe(knowledge, projection, suite.orElseThrow(), anchor, now)) {
                    merged++;
                }
            }
            enforceContactCap(knowledge, now);
        }
        return merged;
    }

    /**
     * Keeps the decoy tracks a seat holds inside the same bound its projections are held to.
     *
     * <p>The store's caps bound live <em>projections</em>. They did not bound what the seat
     * actually held, because a decoy contact outlives the projection behind it by design — it ages
     * out rather than vanishing — while every new launch mints a fresh key and therefore a fresh
     * track. An adversarial review measured four enemy hulls filling a patrol seat's entire
     * twenty-contact budget with sixteen decoys against a per-observer projection cap of six, which
     * collapsed the seat's real-contact capacity to four. A merged decoy at the shallowest tier also
     * refuses eviction by a new detection at the same tier, so the budget stayed full.
     *
     * <p>So the oldest decoy tracks beyond the cap are dropped. They are the ones already decaying
     * with no projection to renew them, which is what a crew sees anyway; what is removed is a
     * track on its way out rather than one being watched.
     */
    private void enforceContactCap(ObserverKnowledge knowledge, TickStamp now) {
        List<ContactRecord> decoys = new ArrayList<>();
        for (ContactRecord record : knowledge.contacts()) {
            if (DecoyIdentity.isDecoy(record.target())) {
                decoys.add(record);
            }
        }
        int over = decoys.size() - store.tuning().maxPerObserver();
        if (over <= 0) {
            return;
        }
        // Oldest first: the ones nothing has renewed for longest.
        decoys.sort(Comparator.comparingLong(record -> record.lastObserved().tick()));
        for (int index = 0; index < over; index++) {
            knowledge.remove(decoys.get(index).target(), now);
        }
    }

    private boolean observe(
            ObserverKnowledge knowledge,
            SpoofProjection projection,
            SensorCapability suite,
            WorldPoint anchor,
            TickStamp now) {
        int heldTicks = knowledge.of(projection.phantom())
                .map(ContactRecord::heldTicks)
                .orElse(0);
        Optional<ScanReturn> earned = projection.returnFor(suite, heldTicks, thresholds);
        if (earned.isEmpty()) {
            // Below this observer's detection floor, so there is no return to merge. A decoy the
            // suite cannot hear is not a quiet contact; it is no contact.
            return false;
        }
        ScanReturn returned = earned.orElseThrow();
        ContactEstimate estimate = projection.believed();
        ObservationGeometry geometry = new ObservationGeometry(
                anchor.distanceTo(estimate.position()),
                SensorGeometry.bearingDegrees(anchor, estimate.position()),
                estimate.velocity().length() > UNDER_WAY_METRES_PER_SECOND,
                // A decoy imitates its launcher's return, so it is read as the launcher is. Any
                // other answer — no relation, or a fixed one — would be a field a real contact at
                // the same tier never carries, and a tell (Issue #224).
                relations.relationOf(projection.emittingShip(), knowledge.context().ship()));
        ShipTruth.Builder decoyTruth = ShipTruth.of(
                projection.phantom(),
                estimate.position(),
                estimate.velocity(),
                estimate.sizeMetres());
        for (ShipTruthContributor contributor : imitated) {
            contributor.contribute(projection.emittingShip(), returned.tier(), decoyTruth);
        }
        ShipTruth truth = decoyTruth.build();
        List<BelievedField> believed = TruthReduction.reduce(
                truth, estimate, geometry, returned.tier(), knowledge.context().grants());
        // spoofed = true, not Observation.genuine. It is server-side only and never reaches a
        // projection, and it is what PermissionedKnowledgeInspector reports to an audited operator
        // asking why a contact is wrong. ADR-0031 D15 says the deception is recorded there; a decoy
        // filed as a genuine return would make the strongest deception the system can produce the
        // one the audit trail calls honest.
        Observation observation = new Observation(
                projection.phantom(),
                returned.tier(),
                returned.confidence(),
                estimate,
                projection.provenance(),
                believed,
                now,
                true);
        return ledger.observe(knowledge.context().id(), observation).accepted();
    }
}
