package dev.voidcraft.domain.conformance;

import dev.voidcraft.domain.conformance.ConformanceReport.CheckResult;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.BodyOffset;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The contract every Ship API adapter must satisfy, executable against any of them.
 *
 * <p>Issue #7 requires the fake and the live Valkyrien Skies adapter to "share contract outcomes,
 * including failure and stale-state cases". Two suites that were written separately would drift
 * apart on exactly the cases that matter, because the interesting ones are the refusals and nobody
 * writes the same refusal twice. This is one suite, run twice: once against
 * {@code voidcraft-adapter-fake} by an ordinary unit test on every build, and once against
 * {@code voidcraft-adapter-vs} inside a running dedicated server by the Issue #7 harness.
 *
 * <p>It returns a report rather than throwing, because one of its two callers is a Fabric mod on a
 * server thread that must finish its tick whatever the suite found. The unit-test caller turns each
 * row back into a JUnit result, so a failure on the fake still reads like a normal test failure.
 *
 * <p><b>It never mutates ship structure.</b> Everything here is a read, a refusal, or a physics
 * publish — which the bridge is designed to absorb. A conformance run against a live server must not
 * be able to damage the world it is measuring, and {@code commit} is covered by the fake's own tests
 * and by the harness's scripted phases instead.
 */
public final class ShipApiConformance {

    /** Model-to-world-to-model must return the same point to within this, at ship scale (ADR-0006 D2). */
    private static final double SHIP_SCALE_TOLERANCE_METRES = 1e-9;

    private final ShipApiBackend backend;
    private final List<CheckResult> results = new ArrayList<>();

    private ShipApiConformance(ShipApiBackend backend) {
        this.backend = backend;
    }

    public static ConformanceReport run(ShipApiBackend backend) {
        ShipApiConformance suite = new ShipApiConformance(backend);
        suite.runAll();
        return new ConformanceReport(backend.name(), suite.results);
    }

    private void runAll() {
        discovery();
        staleness();
        transforms();
        kinematics();
        blockAccess();
        location();
        forceCommands();
        proximity();
        lifecycle();
        scaleRefusal();
    }

    // ---------------------------------------------------------------------
    // Discovery
    // ---------------------------------------------------------------------

    private void discovery() {
        check("discovery.active-set-contains-fixture", () -> {
            if (!backend.directory().activeShips().contains(backend.fixtureShip())) {
                fail("activeShips() does not contain the fixture ship " + backend.fixtureShip()
                        + "; it reported " + backend.directory().activeShips());
            }
        });

        check("discovery.active-set-is-unmodifiable", () -> {
            try {
                backend.directory().activeShips().clear();
                fail("activeShips() handed back a collection a caller can edit");
            } catch (UnsupportedOperationException expected) {
                pass();
            }
        });

        check("discovery.resolve-returns-the-current-handle", () -> {
            ShipHandle resolved = required(backend.directory().resolve(backend.fixtureShip().ship()),
                    "resolve(" + backend.fixtureShip().ship() + ")");
            if (!resolved.equals(backend.fixtureShip())) {
                fail("resolve returned " + resolved + " for a ship whose current handle is "
                        + backend.fixtureShip());
            }
        });

        check("discovery.state-of-the-fixture-is-active", () -> {
            ShipLifecycleState state = required(
                    backend.directory().stateOf(backend.fixtureShip().ship()), "stateOf");
            if (state != ShipLifecycleState.ACTIVE) {
                fail("the fixture ship is " + state + " rather than ACTIVE");
            }
            if (state.commandRefusal().isPresent()) {
                fail("ACTIVE must refuse nothing, but it published " + state.commandRefusal().get());
            }
        });

        check("discovery.unknown-key-is-ship-unknown", () ->
                expectFault(backend.directory().resolve(backend.unknownShipKey()),
                        FaultCode.SHIP_UNKNOWN, "resolve of a key no ship holds"));

        check("discovery.unknown-key-state-is-ship-unknown", () ->
                expectFault(backend.directory().stateOf(backend.unknownShipKey()),
                        FaultCode.SHIP_UNKNOWN, "stateOf a key no ship holds"));
    }

    // ---------------------------------------------------------------------
    // Stale handles — ADR-0006 D1: holding one is not an error, using one is
    // ---------------------------------------------------------------------

    private void staleness() {
        ShipHandle stale = new ShipHandle(backend.fixtureShip().ship(), ShipEpoch.INITIAL);
        boolean fixtureIsFirstIncarnation = stale.equals(backend.fixtureShip());

        check("staleness.superseded-handle-refused-by-state", () -> {
            if (fixtureIsFirstIncarnation) {
                skip("the fixture ship is still on its first epoch, so no superseded handle exists");
            }
            expectFault(backend.state().frameOf(stale), FaultCode.EPOCH_SUPERSEDED, "frameOf a stale handle");
        });

        check("staleness.superseded-handle-refused-by-blocks", () -> {
            if (fixtureIsFirstIncarnation) {
                skip("the fixture ship is still on its first epoch, so no superseded handle exists");
            }
            expectFault(backend.blocks().sample(stale, backend.occupiedCell()),
                    FaultCode.EPOCH_SUPERSEDED, "sample through a stale handle");
        });

        check("staleness.future-handle-is-refused", () -> {
            // A handle whose epoch is ahead of the adapter's own names an incarnation that has not
            // happened. It must not resolve to the ship that exists today, which is precisely the
            // failure epochs exist to prevent.
            ShipHandle future = new ShipHandle(
                    backend.fixtureShip().ship(), backend.fixtureShip().epoch().next());
            ShipResult<ShipFrame> result = backend.state().frameOf(future);
            if (result.isAvailable()) {
                fail("frameOf answered for " + future + ", an incarnation that does not exist yet");
            }
        });

        check("staleness.drain-with-a-stale-handle-delivers-nothing", () -> {
            if (fixtureIsFirstIncarnation) {
                skip("the fixture ship is still on its first epoch, so no superseded handle exists");
            }
            // The ring has to be non-empty, or this asserts nothing. A reviewer deleted the handle
            // guard in ShipPhysicsBridge and watched all 45 rows still pass, because the fixture
            // never ingested a result and every drain was over an empty ring.
            boolean pending = backend.physicsResultIsPending();
            PhysicsDrainSummary summary = backend.physics().drainResults(stale, frame -> {
                throw new AssertionError("a result was delivered for the superseded handle " + stale);
            });
            if (summary.delivered() != 0) {
                fail("drainResults delivered " + summary.delivered() + " frames for a superseded handle");
            }
            if (!pending) {
                fail("no physics result was queued, so the stale-handle refusal was not exercised;"
                        + " a backend that cannot queue one must say so through physicsResultIsPending");
            }
            int[] delivered = {0};
            backend.physics().drainResults(backend.fixtureShip(), frame -> delivered[0]++);
            if (delivered[0] == 0) {
                fail("the backend reported a queued result, but the current handle drained nothing —"
                        + " so the refusal above was over an empty ring after all");
            }
        });
    }

    // ---------------------------------------------------------------------
    // Transforms
    // ---------------------------------------------------------------------

    private void transforms() {
        check("transform.frame-is-available", () -> required(frameOfFixture(), "frameOf"));

        check("transform.scale-is-exactly-one", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            if (!frame.isUnitScale()) {
                fail("frameOf returned a frame at scale " + frame.scale()
                        + "; ADR-0006 D3 requires the adapter to have refused it");
            }
        });

        check("transform.model-world-round-trip-is-within-tolerance", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            ModelPoint origin = backend.occupiedCell().centreInModel();
            ModelPoint returned = frame.toModel(frame.toWorld(origin));
            double error = distance(origin, returned);
            if (!(error <= SHIP_SCALE_TOLERANCE_METRES)) {
                fail("a model-world-model round trip of " + origin + " drifted by " + error
                        + " m, beyond the published ship-scale tolerance of "
                        + SHIP_SCALE_TOLERANCE_METRES + " m");
            }
        });

        check("transform.a-point-and-a-vector-transform-differently", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            ModelPoint asPoint = new ModelPoint(1, 2, 3);
            ModelVector asVector = new ModelVector(1, 2, 3);
            WorldPoint pointInWorld = frame.toWorld(asPoint);
            WorldVector vectorInWorld = frame.toWorld(asVector);

            // The identity always holds, and is worth writing out because getting it wrong is easy:
            //
            //   toWorld(point)  = worldAnchor + R * (p - modelAnchor)
            //   toWorld(vector) = R * v
            //
            // so for the same three numbers their difference is worldAnchor - R * modelAnchor, the
            // frame's effective translation. Asserting the identity rather than merely "they differ"
            // keeps the check meaningful on a ship whose translation happens to be small — and it
            // caught its own first draft, which subtracted worldAnchor alone and was out by
            // |R * modelAnchor|.
            ModelPoint anchor = frame.modelAnchor();
            WorldVector rotatedAnchor =
                    frame.toWorld(new ModelVector(anchor.x(), anchor.y(), anchor.z()));
            WorldPoint origin = frame.worldAnchor();
            double dx = pointInWorld.x() - vectorInWorld.x() - (origin.x() - rotatedAnchor.x());
            double dy = pointInWorld.y() - vectorInWorld.y() - (origin.y() - rotatedAnchor.y());
            double dz = pointInWorld.z() - vectorInWorld.z() - (origin.z() - rotatedAnchor.z());
            double error = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (!(error <= 1e-6)) {
                fail("the point-versus-vector identity failed by " + error + " m: a point transforms"
                        + " with translation and rotation, a vector with rotation alone");
            }
        });

        check("transform.body-offset-round-trips-through-the-frame", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            ModelPoint point = backend.occupiedCell().centreInModel();
            ModelPoint returned = frame.fromBody(frame.toBody(point));
            double error = distance(point, returned);
            if (!(error <= SHIP_SCALE_TOLERANCE_METRES)) {
                fail("a model-body-model round trip drifted by " + error + " m");
            }
            // ADR-0006 D2: the body origin is the transform's model anchor, and is NOT assumed to be
            // the centre of mass. If an adapter anchored body space on the centre of mass instead,
            // this is the check that would notice.
            if (distanceToOrigin(frame.toBody(frame.modelAnchor())) > SHIP_SCALE_TOLERANCE_METRES) {
                fail("the model anchor is not the origin of body space; ADR-0006 D2 defines a body"
                        + " offset as measured from the transform's model anchor");
            }
        });

        check("transform.frame-dimension-is-the-fixture-dimension", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            WorldPoint occupiedInWorld = frame.toWorld(backend.occupiedCell().centreInModel());
            Optional<ShipHandle> found =
                    backend.locator().shipManagingChunkAt(frame.dimension(), occupiedInWorld);
            if (found.isEmpty()) {
                fail("the locator does not recognise " + frame.dimension()
                        + ", the dimension frameOf reported for the same ship");
            }
        });
    }

    // ---------------------------------------------------------------------
    // Kinematics
    // ---------------------------------------------------------------------

    private void kinematics() {
        check("kinematics.snapshot-is-available-or-explicitly-unavailable", () -> {
            ShipResult<ShipKinematics> result = backend.state().kinematicsOf(backend.fixtureShip());
            if (result.isAvailable()) {
                pass();
            }
            FaultCode code = result.fault().orElseThrow().code();
            if (code != FaultCode.PHYSICS_VIEW_UNAVAILABLE) {
                fail("kinematicsOf refused with " + code + "; the only routine refusal for a live,"
                        + " active ship is PHYSICS_VIEW_UNAVAILABLE");
            }
        });

        check("kinematics.mass-is-positive-and-finite", () -> {
            ShipKinematics snapshot = requireKinematics();
            double mass = snapshot.mass().massKg();
            if (!Double.isFinite(mass) || mass <= 0.0) {
                fail("mass is " + mass + " kg");
            }
        });

        check("kinematics.frame-matches-frame-of", () -> {
            ShipKinematics snapshot = requireKinematics();
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            if (!snapshot.frame().dimension().equals(frame.dimension())) {
                fail("the snapshot's frame is in " + snapshot.frame().dimension()
                        + " but frameOf reported " + frame.dimension());
            }
            if (!snapshot.frame().isUnitScale()) {
                fail("a physics view carried a non-unit scale, which ADR-0006 D3 makes structurally"
                        + " impossible; the adapter has bypassed the constructor");
            }
        });

        check("kinematics.carries-both-clocks", () -> {
            ShipKinematics snapshot = requireKinematics();
            if (snapshot.physTickIndex() < 0L) {
                fail("the backend's physics tick index is " + snapshot.physTickIndex());
            }
            if (snapshot.sourceTick().tick() > backend.currentTick().tick()) {
                fail("the snapshot claims server tick " + snapshot.sourceTick().tick()
                        + ", which is ahead of the current tick " + backend.currentTick().tick());
            }
        });

        check("kinematics.velocities-are-finite", () -> {
            ShipKinematics snapshot = requireKinematics();
            requireFinite(snapshot.linearVelocityMetresPerSecond(), "linear velocity");
            requireFinite(snapshot.angularVelocityRadiansPerSecond(), "angular velocity");
        });
    }

    // ---------------------------------------------------------------------
    // Block access
    // ---------------------------------------------------------------------

    private void blockAccess() {
        check("blocks.max-sample-region-is-declared-and-positive", () -> {
            if (backend.blocks().maxSampleRegionCells() <= 0L) {
                fail("maxSampleRegionCells() is " + backend.blocks().maxSampleRegionCells()
                        + "; a caller cannot size a bounded index build against that");
            }
        });

        check("blocks.extent-contains-the-occupied-cell", () -> {
            BlockRegion extent = required(backend.blocks().extentOf(backend.fixtureShip()), "extentOf");
            if (!extent.contains(backend.occupiedCell())) {
                fail("extentOf returned " + extent.min() + ".." + extent.max()
                        + ", which does not contain the occupied cell " + backend.occupiedCell());
            }
        });

        check("blocks.the-occupied-cell-samples-as-solid", () -> {
            BlockSample sample = required(
                    backend.blocks().sample(backend.fixtureShip(), backend.occupiedCell()), "sample");
            if (!sample.solid()) {
                fail("the cell the backend named as occupied sampled as not solid: " + sample);
            }
            if (!sample.cell().equals(backend.occupiedCell())) {
                fail("sample answered about " + sample.cell() + " when asked about "
                        + backend.occupiedCell());
            }
        });

        check("blocks.a-vacant-cell-samples-as-not-solid", () -> {
            BlockSample sample = required(
                    backend.blocks().sample(backend.fixtureShip(), backend.vacantCellInsideClaim()),
                    "sample of a vacant cell");
            if (sample.solid()) {
                fail("the cell the backend named as vacant sampled as solid: " + sample);
            }
        });

        check("blocks.sample-region-returns-one-sample-per-cell", () -> {
            BlockRegion region = BlockRegion.between(
                    backend.occupiedCell(), backend.occupiedCell().offset(1, 1, 1));
            List<BlockSample> samples =
                    required(backend.blocks().sampleRegion(backend.fixtureShip(), region), "sampleRegion");
            if (samples.size() != region.cellCount()) {
                fail("sampleRegion returned " + samples.size() + " samples for a region of "
                        + region.cellCount() + " cells");
            }
        });

        check("blocks.sample-region-is-unmodifiable", () -> {
            BlockRegion region = BlockRegion.of(backend.occupiedCell());
            List<BlockSample> samples =
                    required(backend.blocks().sampleRegion(backend.fixtureShip(), region), "sampleRegion");
            try {
                samples.clear();
                fail("sampleRegion handed back a list a caller can edit");
            } catch (UnsupportedOperationException expected) {
                pass();
            }
        });

        check("blocks.an-oversized-region-is-request-too-large", () -> {
            long limit = backend.blocks().maxSampleRegionCells();
            int edge = (int) Math.ceil(Math.cbrt((double) limit)) + 2;
            BlockRegion region = BlockRegion.between(
                    backend.occupiedCell(), backend.occupiedCell().offset(edge, edge, edge));
            if (region.cellCount() <= limit) {
                fail("the test region of " + region.cellCount() + " cells did not exceed the declared"
                        + " bound of " + limit + "; the check would prove nothing");
            }
            expectFault(backend.blocks().sampleRegion(backend.fixtureShip(), region),
                    FaultCode.REQUEST_TOO_LARGE, "sampleRegion beyond the declared bound");
        });
    }

    // ---------------------------------------------------------------------
    // Location
    // ---------------------------------------------------------------------

    private void location() {
        check("locator.finds-the-ship-from-an-occupied-cell", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            WorldPoint point = frame.toWorld(backend.occupiedCell().centreInModel());
            Optional<ShipHandle> found = backend.locator().shipManagingChunkAt(frame.dimension(), point);
            if (found.isEmpty()) {
                fail("no ship manages the chunk containing " + point + ", which is where the"
                        + " fixture ship's own occupied cell is");
            }
            if (!found.get().equals(backend.fixtureShip())) {
                fail("the chunk at " + point + " is managed by " + found.get()
                        + " rather than by the fixture ship " + backend.fixtureShip());
            }
        });

        check("locator.a-claim-is-not-occupancy", () -> {
            // ADR-0006 D6, and the check most likely to catch a real adapter treating a chunk-claim
            // lookup as a hit. The lookup answers "which ship owns this shipyard chunk", so a
            // consumer must follow it with frameOf and sample. A vacant cell inside the claim
            // therefore answers "yes, this ship" and "no, nothing here" — both, and that is correct.
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            WorldPoint vacantInWorld = frame.toWorld(backend.vacantCellInsideClaim().centreInModel());
            Optional<ShipHandle> found =
                    backend.locator().shipManagingChunkAt(frame.dimension(), vacantInWorld);
            if (found.isEmpty()) {
                skip("the vacant cell the backend named is outside the ship's chunk claim, so this"
                        + " backend cannot demonstrate the claim-is-not-occupancy distinction");
            }
            BlockSample sample = required(
                    backend.blocks().sample(backend.fixtureShip(), backend.vacantCellInsideClaim()),
                    "the mandated follow-up sample");
            if (sample.solid()) {
                fail("the follow-up sample reported a block in the cell the backend named as vacant");
            }
        });

        check("locator.another-dimension-finds-nothing", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            WorldPoint point = frame.toWorld(backend.occupiedCell().centreInModel());

            // A dimension the backend really has, not a fabricated one. Querying a dimension that
            // does not exist is answered "no ship" by any adapter that maps a DimensionKey to a
            // level at all, so it cannot catch the bug this row is written for — an adapter that
            // ignores the dimension when the dimension is real. The fabricated key is still tested
            // second, because refusing an unknown dimension is also part of the contract.
            DimensionKey real = backend.otherRealDimension().orElseGet(() ->
                    skip("this backend has only one dimension, so a real negative control does not"
                            + " exist here"));
            Optional<ShipHandle> inReal = backend.locator().shipManagingChunkAt(real, point);
            if (inReal.isPresent()) {
                fail("the ship's own world point matched " + inReal.get() + " in " + real
                        + ", a dimension it is not in; the locator is ignoring the dimension");
            }
            DimensionKey fabricated = new DimensionKey("voidcraft", "conformance_absent_dimension");
            Optional<ShipHandle> inFabricated =
                    backend.locator().shipManagingChunkAt(fabricated, point);
            if (inFabricated.isPresent()) {
                fail("a world point matched " + inFabricated.get() + " in " + fabricated);
            }
        });

        check("locator.max-intersection-edge-is-declared-and-positive", () -> {
            double edge = backend.locator().maxIntersectionEdgeMetres();
            if (!Double.isFinite(edge) || edge <= 0.0) {
                fail("maxIntersectionEdgeMetres() is " + edge);
            }
        });

        check("locator.an-oversized-box-is-request-too-large", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            double radius = backend.locator().maxIntersectionEdgeMetres();
            WorldAabb tooBig = WorldAabb.around(frame.dimension(), frame.worldAnchor(), radius);
            expectFault(backend.locator().shipsIntersecting(tooBig), FaultCode.REQUEST_TOO_LARGE,
                    "shipsIntersecting beyond the declared edge bound");
        });

        check("locator.a-box-around-the-ship-finds-it", () -> {
            ShipFrame frame = required(frameOfFixture(), "frameOf");
            double radius = Math.min(16.0, backend.locator().maxIntersectionEdgeMetres() / 4.0);
            // Centred on an occupied cell rather than on the frame's world anchor. A backend whose
            // intersection test simply asks whether the box contains the anchor — which the fake's
            // did — passes an anchor-centred box unconditionally, so the row could not distinguish a
            // real intersection test from that one. An occupied cell is a point on the ship that is
            // not the anchor, so the box has to intersect the ship rather than merely straddle a
            // stored coordinate.
            WorldPoint onTheShip = frame.toWorld(backend.occupiedCell().centreInModel());
            WorldAabb box = WorldAabb.around(frame.dimension(), onTheShip, radius);
            List<ShipHandle> found =
                    required(backend.locator().shipsIntersecting(box), "shipsIntersecting");
            if (!found.contains(backend.fixtureShip())) {
                fail("a box of radius " + radius + " m around one of the ship's own occupied cells"
                        + " did not contain it; it reported " + found);
            }

            // And a box nowhere near it must not. Without this the row passes for an adapter that
            // returns every active ship regardless of the box, which a reviewer demonstrated.
            WorldPoint faraway = new WorldPoint(
                    onTheShip.x() + 100_000.0, onTheShip.y(), onTheShip.z() + 100_000.0);
            List<ShipHandle> elsewhere = required(
                    backend.locator().shipsIntersecting(
                            WorldAabb.around(frame.dimension(), faraway, radius)),
                    "shipsIntersecting far from the ship");
            if (elsewhere.contains(backend.fixtureShip())) {
                fail("a box 100 km away also contained the fixture ship, so the intersection test"
                        + " is not testing intersection");
            }
        });
    }

    // ---------------------------------------------------------------------
    // Force commands
    // ---------------------------------------------------------------------

    private void forceCommands() {
        check("physics.publish-accepts-an-advancing-frame", () ->
                backend.physics().publish(actuator(backend.nextFrameVersion())));

        check("physics.publish-refuses-a-non-advancing-frame", () -> {
            long version = backend.nextFrameVersion();
            backend.physics().publish(actuator(version));
            try {
                backend.physics().publish(actuator(version));
                fail("publishing frame version " + version + " twice was accepted; ADR-0002 D3 makes"
                        + " a non-advancing version a defect in the game thread, not backpressure");
            } catch (ShipApiContractViolation expected) {
                pass();
            }
        });

        check("physics.publish-refuses-a-frame-for-another-ship", () -> {
            ShipHandle other = new ShipHandle(backend.unknownShipKey(), ShipEpoch.INITIAL);
            ActuatorFrame frame = new ActuatorFrame(
                    other, backend.nextFrameVersion(), backend.currentTick(),
                    ActuatorGeneration.INITIAL, Wrench.ZERO);
            try {
                backend.physics().publish(frame);
                fail("a frame naming a ship this adapter does not know was accepted");
            } catch (ShipApiContractViolation expected) {
                pass();
            }
        });

        check("physics.draining-reports-a-bounded-summary", () -> {
            boolean pending = backend.physicsResultIsPending();
            int[] delivered = {0};
            PhysicsDrainSummary summary =
                    backend.physics().drainResults(backend.fixtureShip(), frame -> delivered[0]++);
            if (summary.delivered() != delivered[0]) {
                fail("drainResults reported " + summary.delivered() + " delivered frames but called"
                        + " the consumer " + delivered[0] + " times");
            }
            if (summary.droppedBySupersession() < 0) {
                fail("a negative drop count is not a count");
            }
            // Over an empty ring the agreement above is 0 == 0, which every implementation satisfies
            // including one that never calls the consumer at all.
            if (pending && delivered[0] == 0) {
                fail("a result was queued and the drain delivered none of it");
            }
            if (!pending) {
                fail("no physics result was queued, so the summary agreement was asserted over an"
                        + " empty ring and could not have failed");
            }
        });
    }

    // ---------------------------------------------------------------------
    // Proximity
    // ---------------------------------------------------------------------

    private void proximity() {
        check("proximity.a-stationed-actor-is-within-range", () -> {
            ActorKey actor = backend.stationedActor().orElseGet(() ->
                    skip("this backend has no actor standing at a station"));
            ProximityVerdict verdict = required(backend.proximity().evaluate(
                    new ProximityQuery(actor, backend.fixtureShip(), backend.stationCell(), 8.0)),
                    "evaluate");
            if (verdict != ProximityVerdict.WITHIN) {
                fail("an actor at the station evaluated as " + verdict);
            }
        });

        check("proximity.a-distant-station-is-out-of-range", () -> {
            ActorKey actor = backend.stationedActor().orElseGet(() ->
                    skip("this backend has no actor standing at a station"));
            BlockCell faraway = backend.stationCell().offset(4096, 0, 4096);
            ProximityVerdict verdict = required(backend.proximity().evaluate(
                    new ProximityQuery(actor, backend.fixtureShip(), faraway, 4.0)), "evaluate");
            if (verdict != ProximityVerdict.OUT_OF_RANGE) {
                fail("a station 4096 cells away evaluated as " + verdict);
            }
        });

        check("proximity.an-absent-actor-is-not-present", () -> {
            ActorKey actor = backend.absentActor().orElseGet(() ->
                    skip("this backend cannot name an actor that is not on the ship"));
            ProximityVerdict verdict = required(backend.proximity().evaluate(
                    new ProximityQuery(actor, backend.fixtureShip(), backend.stationCell(), 8.0)),
                    "evaluate");
            if (verdict != ProximityVerdict.NOT_PRESENT && verdict != ProximityVerdict.NOT_ON_THIS_SHIP) {
                fail("an actor that is not aboard evaluated as " + verdict);
            }
        });

    }

    // ---------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------

    private void lifecycle() {
        check("lifecycle.a-listener-can-be-registered", () -> {
            backend.lifecycle().addLifecycleListener(transition -> { });
            backend.blocks().addStructureListener(change -> { });
        });

        check("lifecycle.refusals-agree-across-ports", () -> {
            // An earlier revision of this row asserted that every ShipLifecycleState except ACTIVE
            // publishes a refusal code. That is a property of the enum, so it passed identically for
            // every backend and duplicated a voidcraft-model test — a check no adapter could fail is
            // not an adapter check.
            //
            // This asks something an adapter can get wrong and one plausibly would: that a ship it
            // does not know is refused the same way by every port that can refuse. An adapter that
            // returned EPOCH_SUPERSEDED from one port and SHIP_UNKNOWN from another would send a
            // caller obeying the taxonomy into retrying a ship that does not exist, because those
            // two codes are in different fault classes.
            ShipHandle unknown = new ShipHandle(backend.unknownShipKey(), ShipEpoch.INITIAL);
            expectFault(backend.directory().stateOf(unknown.ship()),
                    FaultCode.SHIP_UNKNOWN, "stateOf an unknown ship");
            expectFault(backend.state().frameOf(unknown),
                    FaultCode.SHIP_UNKNOWN, "frameOf an unknown ship");
            expectFault(backend.state().kinematicsOf(unknown),
                    FaultCode.SHIP_UNKNOWN, "kinematicsOf an unknown ship");
            expectFault(backend.blocks().extentOf(unknown),
                    FaultCode.SHIP_UNKNOWN, "extentOf an unknown ship");
            expectFault(backend.blocks().sample(unknown, backend.occupiedCell()),
                    FaultCode.SHIP_UNKNOWN, "sample of an unknown ship");
        });
    }

    // ---------------------------------------------------------------------
    // Scale refusal — ADR-0006 D3
    // ---------------------------------------------------------------------

    private void scaleRefusal() {
        check("scale.a-scaled-ship-is-refused-by-frame-of", () -> {
            ShipHandle scaled = backend.scaledShip().orElseGet(() ->
                    skip("this backend cannot produce a ship at a scale other than one"));
            expectFault(backend.state().frameOf(scaled),
                    FaultCode.UNSUPPORTED_SHIP_SCALE, "frameOf a scaled ship");
        });

        check("scale.a-scaled-ship-is-refused-by-kinematics-of", () -> {
            ShipHandle scaled = backend.scaledShip().orElseGet(() ->
                    skip("this backend cannot produce a ship at a scale other than one"));
            // Refusing only in frameOf left the identical frame reachable through kinematicsOf,
            // because a snapshot embeds a frame. A reviewer found exactly that on Issue #6.
            expectFault(backend.state().kinematicsOf(scaled),
                    FaultCode.UNSUPPORTED_SHIP_SCALE, "kinematicsOf a scaled ship");
        });
    }

    // ---------------------------------------------------------------------
    // Machinery
    // ---------------------------------------------------------------------

    @FunctionalInterface
    private interface Check {
        void run();
    }

    /** Thrown by {@link #fail}; caught by {@link #check} and turned into a reported row. */
    private static final class CheckFailed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        CheckFailed(String message) {
            super(message);
        }
    }

    /** Thrown by {@link #skip}; caught by {@link #check} and turned into a reported row. */
    private static final class CheckSkipped extends RuntimeException {
        private static final long serialVersionUID = 1L;

        CheckSkipped(String message) {
            super(message);
        }
    }

    /** Thrown by {@link #pass}, so a check can stop early having established what it came for. */
    private static final class CheckPassed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        CheckPassed() {
            super(null, null, false, false);
        }
    }

    private void check(String id, Check body) {
        try {
            body.run();
            results.add(new CheckResult(id, CheckOutcome.PASSED, ""));
        } catch (CheckPassed passed) {
            results.add(new CheckResult(id, CheckOutcome.PASSED, ""));
        } catch (CheckSkipped skipped) {
            results.add(new CheckResult(id, CheckOutcome.SKIPPED, skipped.getMessage()));
        } catch (CheckFailed failed) {
            results.add(new CheckResult(id, CheckOutcome.FAILED, failed.getMessage()));
        } catch (RuntimeException | AssertionError unexpected) {
            // An adapter that throws where the contract says it returns a fault has failed the
            // contract, and the suite must report that rather than abandoning the run.
            results.add(new CheckResult(id, CheckOutcome.FAILED,
                    "threw " + unexpected.getClass().getName() + ": " + unexpected.getMessage()));
        }
    }

    private static <T> T fail(String message) {
        throw new CheckFailed(message);
    }

    private static <T> T skip(String message) {
        throw new CheckSkipped(message);
    }

    private static void pass() {
        throw new CheckPassed();
    }

    private <T> T required(ShipResult<T> result, String what) {
        if (result.isAvailable()) {
            return result.value().orElseThrow();
        }
        return fail(what + " was refused with " + result.fault().orElseThrow().code());
    }

    private void expectFault(ShipResult<?> result, FaultCode expected, String what) {
        if (result.isAvailable()) {
            fail(what + " returned a value where " + expected + " was required");
        }
        FaultCode actual = result.fault().orElseThrow().code();
        if (actual != expected) {
            fail(what + " was refused with " + actual + " rather than " + expected);
        }
    }

    private ShipResult<ShipFrame> frameOfFixture() {
        return backend.state().frameOf(backend.fixtureShip());
    }

    private ShipKinematics requireKinematics() {
        ShipResult<ShipKinematics> result = backend.state().kinematicsOf(backend.fixtureShip());
        if (result.isAvailable()) {
            return result.value().orElseThrow();
        }
        return skip("no physics result has been ingested for this ship yet ("
                + result.fault().orElseThrow().code() + ")");
    }

    private ActuatorFrame actuator(long frameVersion) {
        return new ActuatorFrame(
                backend.fixtureShip(),
                frameVersion,
                backend.currentTick(),
                ActuatorGeneration.INITIAL,
                Wrench.ZERO);
    }

    private static void requireFinite(WorldVector vector, String what) {
        if (!Double.isFinite(vector.x()) || !Double.isFinite(vector.y()) || !Double.isFinite(vector.z())) {
            fail(what + " is not finite: " + vector);
        }
    }

    private static double distance(ModelPoint a, ModelPoint b) {
        return a.minus(b).length();
    }

    private static double distanceToOrigin(BodyOffset offset) {
        return Math.sqrt(offset.x() * offset.x() + offset.y() * offset.y() + offset.z() * offset.z());
    }
}
