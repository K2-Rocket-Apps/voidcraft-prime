package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObservationGeometry;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SensorWorldView;
import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.SensorGeometry;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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
 * <p>The believed fields are built by reducing a truth synthesised from the projection at {@link
 * SpoofProjection#TIER}, through {@link TruthReduction} — the same one-way function every real
 * observation goes through. Not a hand-assembled field list: a hand-assembled list is a list that
 * can disagree with what a real contact at that tier carries, and any disagreement is a tell.
 */
@CalledOn(ThreadRole.GAME)
public final class DecoyContactMerge {

    /** The sweep's own threshold for calling a target under way, so a decoy reports it the same. */
    private static final double UNDER_WAY_METRES_PER_SECOND = 0.5;

    private final SpoofProjectionStore store;
    private final KnowledgeLedger ledger;
    private final SensorWorldView world;

    /**
     * @param store the bounded projections a decoy launcher has placed
     * @param ledger the per-observer knowledge a decoy is merged into
     * @param world how an observer's hull is located, for the range and bearing a decoy reports
     */
    public DecoyContactMerge(
            SpoofProjectionStore store, KnowledgeLedger ledger, SensorWorldView world) {
        this.store = Objects.requireNonNull(store, "store");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.world = Objects.requireNonNull(world, "world");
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
            WorldPoint anchor = frame.orElseThrow().toWorld(ModelPoint.ORIGIN);
            for (SpoofProjection projection : projections) {
                if (!projection.activeAt(now)) {
                    // Not removed, merely not renewed. See the class note on expiry.
                    continue;
                }
                if (observe(knowledge, projection, anchor, now)) {
                    merged++;
                }
            }
        }
        return merged;
    }

    private boolean observe(
            ObserverKnowledge knowledge,
            SpoofProjection projection,
            WorldPoint anchor,
            TickStamp now) {
        ContactEstimate estimate = projection.believed();
        ObservationGeometry geometry = new ObservationGeometry(
                anchor.distanceTo(estimate.position()),
                SensorGeometry.bearingDegrees(anchor, estimate.position()),
                estimate.velocity().length() > UNDER_WAY_METRES_PER_SECOND);
        ShipTruth truth = ShipTruth.of(
                        projection.phantom(),
                        estimate.position(),
                        estimate.velocity(),
                        estimate.sizeMetres())
                .build();
        List<BelievedField> believed = TruthReduction.reduce(
                truth, estimate, geometry, projection.tier(), knowledge.context().grants());
        Observation observation = Observation.genuine(
                projection.phantom(),
                projection.tier(),
                projection.confidence(),
                estimate,
                projection.provenance(),
                believed,
                now);
        return ledger.observe(knowledge.context().id(), observation).accepted();
    }
}
