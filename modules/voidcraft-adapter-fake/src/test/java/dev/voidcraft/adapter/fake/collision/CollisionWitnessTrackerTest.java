package dev.voidcraft.adapter.fake.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.collision.CollisionGeometryPort;
import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.domain.collision.CollisionWitnessTracker;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Classification;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Reason;
import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.domain.surface.HullSurfaceIndex;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.ContactBody;
import dev.voidcraft.model.collision.ContactMath;
import dev.voidcraft.model.collision.ContactSolution;
import dev.voidcraft.model.collision.ContactTrace;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class CollisionWitnessTrackerTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final BlockCell HULL = new BlockCell(0, 0, 0);
    private static final BlockCell WALL = new BlockCell(2, 0, 0);
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final MassProperties MASS = new MassProperties(100, new BlockCell(0, 0, 0).centreInModel());
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(16, 0, 0, 0, 16, 0, 0, 0, 16);
    private final FakeShipWorld world = new FakeShipWorld();
    private final CollisionStepRing ring = new CollisionStepRing(4);
    private final HullSurfaceIndex surfaces = new HullSurfaceIndex(world.directory(), world.blocks());
    private final Geometry geometry = new Geometry();
    private ActuatorGeneration generation = ActuatorGeneration.INITIAL;
    private final CollisionWitnessTracker tracker = new CollisionWitnessTracker(ring, surfaces, world.directory(),
            world.state(), world.blocks(), geometry, ignored -> generation);
    private final ShipHandle ship;

    CollisionWitnessTrackerTest() {
        world.sectionReads(true);
        var key = world.addShip(frame(0.8), MASS, Map.of(HULL, PLATE));
        ship = world.directory().resolve(key).orElseThrow();
        surfaces.demand(key, new TickStamp(1));
        surfaces.tick(new TickStamp(1));
    }

    private static CollisionStepRing.Body owned(CollisionStepRing.Body b, ShipHandle peer) {
        return peer == null ? b.withOwnedTerrain() : b.withOwnedPeer(peer);
    }

    @Test
    void ownedRidgeIntervalDoesNotReissueDamageWhenNativeContactResumes() {
        offer(1, List.of(owned(body(ship, 1, .8, 130), null)));
        offer(2, .99, -1);
        run();
        assertTrue(tracker.latest().results().stream().noneMatch(row -> row.witness().isPresent()));
    }

    @Test
    void ownershipStartingAfterAnImpactCannotEraseIt() {
        offer(1, .8, 130);
        offer(2, List.of(owned(body(ship, 2, .99, -1), null)));
        run();
        assertEquals(130, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void aTerrainClaimAndTwoShipFiltersAccumulateRegardlessOfOrder() {
        var other = world.directory().resolve(world.addShip(pairFrame(.98, 0), MASS, Map.of(HULL, PLATE)))
                .orElseThrow();
        var third = world.directory().resolve(world.addShip(frame(400), MASS, Map.of(HULL, PLATE))).orElseThrow();
        var first = pairBody(ship, 1, 0, 0, 10, 0);
        var combined = first.withOwnedPeer(other).withOwnedTerrain().withOwnedPeer(third);
        assertEquals(new CollisionStepRing.Ownership(true, java.util.Set.of(other, third)), combined.ownership());
        var all = combined.ownership();
        org.junit.jupiter.api.Assertions.assertSame(all, first.withConfirmedFilters(all).ownership());
        assertEquals(combined, first.withOwnedPeer(third).withConfirmedFilters(
                new CollisionStepRing.Ownership(true, java.util.Set.of(other))));
        assertEquals(combined, combined.withConfirmedFilters(CollisionStepRing.Ownership.NONE));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                first.withConfirmedFilters(new CollisionStepRing.Ownership(false, java.util.Set.of(ship))));
        assertEquals(combined, first.withOwnedTerrain().withOwnedPeer(third).withOwnedPeer(other));
        assertEquals(combined, combined.withOwnedPeer(other).withOwnedTerrain());
        assertEquals(CollisionStepRing.Ownership.NONE, first.ownership());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> first.withOwnedPeer(ship));
        surfaces.demand(other.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        offer(1, List.of(combined, pairBody(other, 1, .98, 0, 0, 0)));
        offer(2, List.of(pairBody(other, 2, .98, 0, 0, .1), pairBody(ship, 2, 0, .5, 10, -.1)));
        run();
        assertTrue(tracker.latest().results().stream().noneMatch(row -> row.witness().isPresent()));
    }

    @Test
    void ownedFlankDoesNotBecomeAnotherSlidingWitnessWhenPairOrderReverses() {
        var other = world.directory().resolve(world.addShip(pairFrame(.98, 0), MASS, Map.of(HULL, PLATE)))
                .orElseThrow();
        surfaces.demand(other.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        offer(1, List.of(owned(pairBody(other, 1, .98, 0, 0, 0), ship), pairBody(ship, 1, 0, 0, 10, 0)));
        offer(2, List.of(pairBody(ship, 2, 0, .5, 10, -.1), pairBody(other, 2, .98, 0, 0, .1)));
        run();
        assertTrue(tracker.latest().results().stream().noneMatch(row -> row.witness().isPresent()));
    }

    @Test
    void shipPairOwnershipDoesNotHideANativeRidgeHit() {
        var other = world.directory().resolve(world.addShip(frame(400), MASS, Map.of(HULL, PLATE))).orElseThrow();
        offer(1, List.of(owned(body(ship, 1, .8, 130), other)));
        offer(2, .99, -1);
        run();
        assertEquals(130, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void terrainOwnershipStillObservesAnUnrelatedHullSlide() {
        var other = world.directory().resolve(world.addShip(pairFrame(.98, 0), MASS, Map.of(HULL, PLATE)))
                .orElseThrow();
        surfaces.demand(other.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        offer(1, List.of(owned(pairBody(ship, 1, 0, 0, 10, 0), null), pairBody(other, 1, .98, 0, 0, 0)));
        offer(2, List.of(pairBody(ship, 2, 0, .5, 10, -.1), pairBody(other, 2, .98, 0, 0, .1)));
        run();
        assertInstanceOf(CollisionWitness.Body.class, onlyWitness().bodyB());
    }

    @Test
    void aFrozenOwnedSampleStillInvalidatesAnEarlierForecast() {
        tracker.useResistance((who, cell) -> 400);
        offer(1, -.2, 10);
        offer(2, .3, 10);
        tracker.ingest();
        tracker.discover(new TickStamp(2), CollisionConfig.DEFAULTS, 11);
        var b = owned(body(ship, 3, .8, 10), null);
        var frozen = new CollisionStepRing.Body(b.sample(), b.deltaSeconds(), b.fixed(), b.sleeping(), true,
                b.unmodelledForces(), b.motionGeneration(), b.knownLinearAcceleration(), b.ownership());
        assertTrue(ring.resistance(List.of(frozen)).isEmpty());
        assertTrue(ring.resistance(List.of(body(ship, 4, .8, 10))).isEmpty());
    }

    @Test
    void aForecastCannotPushAnOwnedHullOrSurviveTheHandoff() {
        tracker.useResistance((who, cell) -> 400);
        offer(1, -.2, 10);
        offer(2, .3, 10);
        tracker.ingest();
        tracker.discover(new TickStamp(2), CollisionConfig.DEFAULTS, 11);
        assertTrue(ring.resistance(List.of(owned(body(ship, 3, .8, 10), null))).isEmpty());
        assertTrue(ring.resistance(List.of(body(ship, 4, .8, 10))).isEmpty());
    }

    @Test
    void approachSuppliesOnlyOneLoadAtTheActualSubstepAndNeverOnRemovedGeometry() {
        tracker.useResistance((who, cell) -> 400);
        offer(1, -.2, 10);
        offer(2, .3, 10);
        tracker.ingest();
        tracker.discover(new TickStamp(2), CollisionConfig.DEFAULTS, 11);
        assertTrue(tracker.latest().results().stream().noneMatch(row -> row.witness().isPresent()));
        assertTrue(ring.resistance(List.of(body(ship, 3, .3, 10))).isEmpty());
        var current = List.of(body(ship, 4, .8, 10));
        var loads = ring.resistance(current);
        assertEquals(1, loads.size());
        assertTrue(loads.get(0).impulse().x() < 0);
        assertTrue(ring.resistance(current).isEmpty());

        offer(3, .8, 10);
        tracker.ingest();
        tracker.discover(new TickStamp(3), CollisionConfig.DEFAULTS, 11);
        ring.invalidateResistance();
        assertTrue(ring.resistance(current).isEmpty());
    }

    @Test
    void configuredSpeedCeilingAlsoFencesTheResistanceCallback() {
        tracker.useResistance((who, cell) -> 400);
        offer(1, -.2, 10);
        offer(2, .3, 10);
        tracker.ingest();
        var cfg = CollisionConfig.DEFAULTS;
        var caps = new dev.voidcraft.model.collision.CollisionCaps(100_000_000L, 256, 8, 64, 5);
        tracker.discover(new TickStamp(2),
                new CollisionConfig(cfg.gates(), cfg.dimensions(), caps, cfg.calibration()), 11);
        assertTrue(ring.resistance(List.of(body(ship, 4, .8, 10))).isEmpty());
    }

    @Test
    void reachedMountainLedgeAtHelmSpeedWithAResolvedStopIsAnImpact() {
        offer(1, 0.8, 130);
        offer(2, 0.99, -1);
        run();
        assertEquals(130, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void rapidReboundFromExposedMountainFaceMustFitTheRemainingStep() {
        // The hull reaches x=1 after 0.0025 s. The outward response at 20 m/s explains the gap.
        offer(1, .8, 80);
        offer(2, .05, -20);
        run();
        assertEquals(80, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void directResponseWhileTheWitnessIsStillInsideTheRidgeIsNotTunnelling() {
        offer(1, .8, 111);
        offer(2, 1.12, 2.3);
        run();
        assertEquals(111, onlyWitness().closingSpeed(), 1e-6);
    }

    // Helm flight alpiner: the swept point entered 0.65 m of rock at 140 m/s.
    // The native response arrived one callback later. The first sample alone had no impulse.
    private void enterRidge() {
        offer(1, -5.35, 140);
        offer(2, 1.65, 140);
        run();
        assertReason(Reason.NO_RESPONSE);
    }

    @Test
    void aDelayedLoadCanSlowTheSamePointInsideSolidBackingWithoutReversingIt() {
        // Ridge 17, 41156. The point advanced another 0.106 m, still inside the
        // second full voxel, at 4.72 m/s. Use the fixture's longer 50 ms step.
        geometry.backing = 3;
        offer(1, -4.35, 140);
        offer(2, 2.65, 140);
        run();
        assertReason(Reason.NO_RESPONSE);
        offer(3, 2.90, 4.72);
        run();
        var hit = onlyWitness();
        assertEquals(140, hit.closingSpeed(), 1e-6);
        assertEquals(2, hit.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(3, hit.bodyA().after().kinematics().physTickIndex());
    }

    @Test
    void aDelayedLoadCanCompressTheEntryCellWithoutARebound() {
        enterRidge();
        offer(3, 1.9, 4.72);
        run();
        assertEquals(140, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void motionBackThroughTheEntryCannotExplainAnInwardVelocity() {
        enterRidge();
        offer(3, 1.31, 4.72);
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void anUnexplainedShortAdvanceAtHighSpeedIsNotEvidenceOfCompression() {
        enterRidge();
        offer(3, 1.67, 70);
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void aDelayedReversalInsideTheSameRidgeCarriesOneMeasuredImpulse() {
        enterRidge();
        offer(3, 1.31, -20);
        run();
        var witness = onlyWitness();
        assertEquals(140, witness.closingSpeed(), 1e-6);
        assertEquals(2, witness.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(3, witness.bodyA().after().kinematics().physTickIndex());
    }

    // ridgeProbe, 40868/40874. The tracked corner entered two solid layers, then reversed
    // 0.189 m along the normal and finished 0.020 m above the side of the second cell.
    private void leaveRidge(double x, double z, double vz, double vx) {
        geometry.backing = 3;
        offer(1, List.of(pairBody(ship, 1, -4.014, .96, 0, 130)));
        offer(2, List.of(pairBody(ship, 2, 2.486, .96, 0, 130)));
        run();
        assertReason(Reason.NO_RESPONSE);
        offer(3, List.of(pairBody(ship, 3, x, z, vz, vx)));
        run();
    }

    @Test
    void anEmbeddedBowReversingOffTheSideOfARidgeCanLoadItsEntryFace() {
        leaveRidge(2.297, 1.001, 1.2, -15.76);
        var witness = onlyWitness();
        assertEquals(130, witness.closingSpeed(), 1e-6);
        assertEquals(2, witness.bodyA().beforeResponse().kinematics().physTickIndex());
    }

    @Test
    void passingThroughTheSideWithoutRetreatingCannotAuthorizeTheEntryHit() {
        leaveRidge(2.51, 1.001, 1.2, -15.76);
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void exitingTheSideFasterThanTheMeasuredReboundCannotAuthorizeTheEntryHit() {
        leaveRidge(2.297, 1.12, 1.2, -15.76);
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void motionTowardTheRockCannotExplainClearanceAtItsSide() {
        leaveRidge(2.297, 1.001, -1, -15.76);
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void aDelayedReversalWithTwoVerifiedSolidLayersKeepsTheFirstContact() {
        geometry.backing = 3;
        enterRidge();
        offer(3, 2.31, -20);
        run();
        assertEquals(140, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void aDelayedReversalBeyondAnAirPocketIsNotEvidenceForTheFirstRidge() {
        geometry.backing = 4;
        enterRidge();
        offer(3, 3.31, -20);
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void aDelayedThroughPassCannotBeRescuedByEntryAlone() {
        enterRidge();
        offer(3, 2.31, 70);
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void rockStillUnderLoadMustBeResweptUntilTheMeasuredStop() {
        // On cutv, 130.98 m/s, the peak response at callback 8414 came several
        // callbacks after the leading point first entered the hillside.
        geometry.ridge = true;
        offer(1, -.25, 130);
        offer(2, 6.25, 130);
        offer(3, 12.75, 130);
        offer(4, 19.25, 130);
        run();
        assertReason(Reason.NO_RESPONSE);
        offer(5, 19.35, 2);
        run();
        var hit = onlyWitness();
        assertEquals(130, hit.closingSpeed(), 1e-6);
        assertEquals(3, hit.bodyA().before().kinematics().physTickIndex());
        assertEquals(4, hit.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(5, hit.bodyA().after().kinematics().physTickIndex());
        assertEquals(20, ((CollisionWitness.Terrain) hit.bodyB()).cell().x());
    }

    @Test
    void aBreakInTheRockCannotCarryAFormerEntryToAnEmbeddedStop() {
        geometry.ridge = true;
        geometry.voidAt = 10;
        offer(1, -.25, 130);
        offer(2, 6.25, 130);
        offer(3, 12.75, 130);
        run();
        assertReason(Reason.NO_RESPONSE);
        offer(4, 12.85, 2);
        run();
        assertTrue(tracker.latest().results().stream().noneMatch(row -> row.witness().isPresent()));
    }

    @Test
    void aSweepEndingInTheSecondSolidVoxelCanStillObserveTheNextImpulse() {
        // repeatv, callback 8060 entered more than one cell before the response on 8066.
        geometry.backing = 3;
        offer(1, -4.2, 130);
        offer(2, 2.3, 130);
        run();
        assertReason(Reason.NO_RESPONSE);
        offer(3, 2.25, -1);
        run();
        assertEquals(130, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void endPointInAnIsolatedSecondRockIsNotContinuousBacking() {
        geometry.backing = 4;
        offer(1, -3.2, 130);
        offer(2, 3.3, 130);
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void aReversingBowCanStillBearOnTheRockAfterItsTrackedPointSlipsOffTheEdge() {
        // cutasync callback 38930. The tracked point ended 23 mm past a side edge
        // and 22 mm behind the face. Check the original pair in the measured pose.
        offer(1, List.of(pairBody(ship, 1, .8, .8, 0, 135)));
        offer(2, List.of(pairBody(ship, 2, 1.022, .923, 2.5, -39)));
        run();
        assertEquals(135, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void aReversalOutsideTheSideOfTheRockDoesNotProveTheRockBoreLoad() {
        offer(1, List.of(pairBody(ship, 1, .8, .8, 0, 135)));
        offer(2, List.of(pairBody(ship, 2, 1.022, 1.001, 5, -39)));
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void touchingOnlyTheSideCannotSubstituteForTheEntryFace() {
        offer(1, List.of(pairBody(ship, 1, .8, .8, 0, 135)));
        offer(2, List.of(pairBody(ship, 2, 1.2, .923, 2.5, -39)));
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void leavingTheFirstRockCannotHideADistinctLoadedColumn() {
        // Flight 7 had a glancing corner followed by other parallel sweeps during
        // the same response. The first pair by itself failed the geometry check.
        twoRocks(2.022);
        var hit = onlyWitness();
        assertEquals(new BlockCell(-1, 0, 4), hit.bodyA().cell());
        assertEquals(geometry.stern, ((CollisionWitness.Terrain) hit.bodyB()).cell());
        assertEquals(135, hit.closingSpeed(), 1e-6);
    }

    @Test
    void leavingBothRocksCannotCreateAnImpactFromAnUnrelatedResponse() {
        twoRocks(3.022);
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    private void twoRocks(double end) {
        var hull = Map.of(HULL, PLATE, new BlockCell(-1, 0, 4), PLATE);
        var other = world.directory().resolve(world.addShip(frame(.8), MASS, hull)).orElseThrow();
        surfaces.demand(other.ship(), new TickStamp(2));
        surfaces.tick(new TickStamp(2));
        geometry.broad = true;
        geometry.stern = new BlockCell(2, 0, 4);
        offer(1, List.of(body(other, 1, .8, 135)));
        offer(2, List.of(body(other, 2, end, -39)));
        run();
    }

    @Test
    void aReversalAfterTheBowCrossedTheRearFaceCannotAuthorizeAnEntryHit() {
        offer(1, .8, 135);
        offer(2, 2.022, -39);
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void aRidgeCannotClaimAnImpactWhenThePointLeftThroughTheBack() {
        offer(1, .8, 111);
        offer(2, 2.12, 2.3);
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void aThinRidgeCrossedWithoutStoppingDoesNotClaimAnUnrelatedResponse() {
        offer(1, 0.8, 130);
        offer(2, 6.8, 105);
        run();
        assertReason(Reason.OUT_OF_ENVELOPE);
    }

    @Test
    void fallingOntoASingleExposedFloorLayerWithAMeasuredStop() {
        geometry.floor = true;
        offer(1, List.of(vertical(ship, 1, 0.3, -60)));
        offer(2, List.of(vertical(ship, 2, 0.001, 1)));
        run();
        assertEquals(new WorldVector(0, 1, 0), onlyWitness().normal());
    }

    @Test
    void upwardFlightStrikesTheUndersideAndTransfersMomentum() {
        var target = world.directory().resolve(world.addShip(frame(0), MASS, Map.of(HULL, PLATE))).orElseThrow();
        surfaces.demand(target.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        offer(1, List.of(vertical(ship, 1, 1, 60), vertical(target, 1, 2.5, 0)));
        offer(2, List.of(vertical(ship, 2, 1.75, 30), vertical(target, 2, 2.75, 30)));
        run();
        var contact = onlyWitness();
        assertEquals(new WorldVector(0, -1, 0), contact.normal());
        assertEquals(60, contact.closingSpeed(), 1e-6);
        assertEquals(0, ((CollisionWitness.Body) contact.bodyB()).point().y(), 1e-6);
    }

    @Test
    void aMeasuredUndersideEntryDoesNotHideTheNextLayerOrGrantAnotherImpact() {
        layeredUnderside(true, false);
    }

    @Test
    void aShipSpawnedInOverlapCannotEstablishALoadedUnderside() {
        layeredUnderside(false, false);
    }

    @Test
    void aStepGapInvalidatesAnEarlierUndersideEntry() {
        layeredUnderside(true, true);
    }

    private void layeredUnderside(boolean measured, boolean gap) {
        var target = world.directory().resolve(world.addShip(frame(0), MASS,
                Map.of(HULL, PLATE, new BlockCell(0, 1, 0), PLATE))).orElseThrow();
        surfaces.demand(target.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        geometry.broad = true;
        var book = new ContactEpisodeBook(1, java.util.Set.of());
        if (measured) {
            offer(1, List.of(vertical(ship, 1, 1, 78), vertical(target, 1, 2.5, 0)));
        }
        offer(2, List.of(vertical(ship, 2, 2.2, 71), vertical(target, 2, 2.55, 7)));
        run();
        if (measured) {
            assertEquals(78, onlyWitness().closingSpeed(), 1e-6);
            book.observe(tracker.latest(), 2, CollisionConfig.DEFAULTS, key -> true);
        }
        if (gap) {
            offer(4, List.of(vertical(ship, 4, 2.2, 71), vertical(target, 4, 2.55, 7)));
        }
        int n = gap ? 5 : 3;
        offer(n, List.of(vertical(ship, n, 3.08, 38), vertical(target, n, 2.92, 40)));
        run();
        if (!measured || gap) {
            assertReason(Reason.INITIAL_OVERLAP);
            assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
            return;
        }
        var again = onlyWitness();
        assertEquals(64, again.closingSpeed(), 1e-6);
        assertEquals(1, ((CollisionWitness.Body) again.bodyB()).cell().y());
        book.observe(tracker.latest(), 3, CollisionConfig.DEFAULTS, key -> true);
        var episodes = book.snapshot().open();
        assertEquals(1, episodes.size());
        assertEquals(1, episodes.get(0).continuing());
        assertEquals(1, episodes.get(0).entries().stream()
                .filter(e -> e.type() == dev.voidcraft.model.collision.EpisodeRecord.EntryType.IMPACT).count());
    }

    @Test
    void anIntermediateCompressionStepCannotHideTheNextUndersideLayer() {
        checkIntermediateCompression(true);
    }

    @Test
    void restingInsideAnEarlierOverlapCannotCarryItIntoANewStrike() {
        checkIntermediateCompression(false);
    }

    private void checkIntermediateCompression(boolean advancing) {
        var target = world.directory().resolve(world.addShip(frame(0), MASS,
                Map.of(HULL, PLATE, new BlockCell(0, 1, 0), PLATE))).orElseThrow();
        surfaces.demand(target.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        geometry.broad = true;
        offer(1, List.of(vertical(ship, 1, 1, 48), vertical(target, 1, 2.5, 0)));
        offer(2, List.of(vertical(ship, 2, 1.7, 36), vertical(target, 2, 2.6, 12)));
        run();
        assertEquals(48, onlyWitness().closingSpeed(), 1e-6);
        // The same two cells continue to compress without reaching the backing yet.
        if (advancing) {
            offer(3, List.of(vertical(ship, 3, 2.3, 36), vertical(target, 3, 2.8, 12)));
        } else {
            offer(3, List.of(vertical(ship, 3, 2.5, 24), vertical(target, 3, 2.6, 24)));
        }
        offer(4, List.of(vertical(ship, 4, 2.9, 36), vertical(target, 4, 3.0, 12)));
        run();
        assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
        offer(5, List.of(vertical(ship, 5, 3.35, 23), vertical(target, 5, 3.35, 25)));
        run();
        if (!advancing) {
            assertReason(Reason.INITIAL_OVERLAP);
            assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
            return;
        }
        var next = onlyWitness();
        assertEquals(24, next.closingSpeed(), 1e-6);
        assertEquals(1, ((CollisionWitness.Body) next.bodyB()).cell().y());
    }

    @Test
    void rotationCanStrikeAFreshUndersideWhileTheFirstContactStillOverlaps() {
        rotatingPair(true);
    }

    @Test
    void anUnexplainedOverlapCannotEstablishTheSameRotatingStrike() {
        rotatingPair(false);
    }

    private void rotatingPair(boolean entered) {
        var lower = world.directory().resolve(world.addShip(frame(0), MASS,
                Map.of(HULL, PLATE, new BlockCell(0, 0, 20), PLATE))).orElseThrow();
        var upper = world.directory().resolve(world.addShip(frame(0), MASS,
                Map.of(HULL, PLATE, new BlockCell(0, 1, 20), PLATE))).orElseThrow();
        surfaces.demand(lower.ship(), new TickStamp(1));
        surfaces.demand(upper.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        geometry.broad = true;
        if (entered) {
            offer(1, List.of(vertical(lower, 1, 1, 60), vertical(upper, 1, 2.5, 0)));
        }
        offer(2, List.of(pitching(lower, 2, 1.6, 20, -0.03, -2.5), vertical(upper, 2, 2.55, 24)));
        run();
        var book = new ContactEpisodeBook(1, java.util.Set.of());
        if (entered) {
            assertEquals(60, onlyWitness().closingSpeed(), 1e-6);
            book.observe(tracker.latest(), 2, CollisionConfig.DEFAULTS, key -> true);
        }
        offer(3, List.of(pitching(lower, 3, 1.88, 10, -0.055, -1), vertical(upper, 3, 3, 35)));
        run();
        if (!entered) {
            assertReason(Reason.INITIAL_OVERLAP);
            assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
            return;
        }
        var next = onlyWitness();
        assertEquals(20, next.bodyA().cell().z());
        assertTrue(next.closingSpeed() > 40);
        book.observe(tracker.latest(), 3, CollisionConfig.DEFAULTS, key -> true);
        assertEquals(1, book.snapshot().open().size());
        assertEquals(1, book.snapshot().open().get(0).pulses());
    }

    private CollisionStepRing.Body pitching(ShipHandle handle, int step, double y, double speed,
            double angle, double rate) {
        var pose = new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(0, y, 0),
                Rotation.ofAxisAngle(1, 0, 0, angle), 1);
        var state = new ShipKinematics(handle, pose, MASS, INERTIA, new WorldVector(0, speed, 0),
                new WorldVector(rate, 0, 0), new TickStamp(1), step);
        var sample = new CollisionWitness.Sample(state, ActuatorGeneration.INITIAL, 1, step, step);
        return new CollisionStepRing.Body(sample, 1.0 / 60, false, false, false, false,
                geometry.motionGeneration, Optional.of(new WorldVector(0, -9.80665, 0)));
    }

    @Test
    void simultaneousEntriesCanLoadTheBackingOfEitherColumn() {
        var beside = new BlockCell(1, 0, 0);
        var above = new BlockCell(1, 1, 0);
        var lower = world.directory().resolve(world.addShip(frame(0), MASS,
                Map.of(HULL, PLATE, beside, PLATE))).orElseThrow();
        var upper = world.directory().resolve(world.addShip(frame(0), MASS,
                Map.of(HULL, PLATE, beside, PLATE, above, PLATE))).orElseThrow();
        for (var handle : List.of(lower, upper)) {
            surfaces.demand(handle.ship(), new TickStamp(1));
        }
        surfaces.tick(new TickStamp(1));
        geometry.broad = true;
        offer(1, List.of(vertical(lower, 1, 1, 78), vertical(upper, 1, 2.5, 0)));
        offer(2, List.of(vertical(lower, 2, 2.2, 71), vertical(upper, 2, 2.55, 7)));
        run();
        assertEquals(2, tracker.latest().counts().get(Reason.MEASURED));
        offer(3, List.of(vertical(lower, 3, 3.08, 38), vertical(upper, 3, 2.92, 40)));
        run();
        var witness = onlyWitness();
        assertEquals(above, ((CollisionWitness.Body) witness.bodyB()).cell());
    }

    @Test
    void theNextLayerCanFollowAnEntryWhoseImpulseWasReportedOneStepLater() {
        var target = world.directory().resolve(world.addShip(frame(0), MASS,
                Map.of(HULL, PLATE, new BlockCell(0, 1, 0), PLATE))).orElseThrow();
        surfaces.demand(target.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        geometry.broad = true;
        offer(1, List.of(vertical(ship, 1, 1, 78), vertical(target, 1, 2.5, 0)));
        offer(2, List.of(vertical(ship, 2, 2.3, 78), vertical(target, 2, 2.5, 0)));
        run();
        assertReason(Reason.NO_RESPONSE);
        offer(3, List.of(vertical(ship, 3, 2.43, 71), vertical(target, 3, 2.6, 7)));
        run();
        assertEquals(78, onlyWitness().closingSpeed(), 1e-6);
        offer(4, List.of(vertical(ship, 4, 3.08, 38), vertical(target, 4, 2.92, 40)));
        run();
        assertEquals(64, onlyWitness().closingSpeed(), 1e-6);
    }

    @Test
    void broadIdleKeelNeedsOnlyOneVerifiedBearingButAFallStillLoadsTheFace() {
        var hull = new java.util.HashMap<BlockCell, BlockTypeId>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                hull.put(new BlockCell(x, 0, z), PLATE);
            }
        }
        var handle = world.directory().resolve(world.addShip(frame(0), MASS, hull)).orElseThrow();
        surfaces.demand(handle.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        geometry.broad = true;
        geometry.rock = BlockRegion.between(new BlockCell(0, -1, 0), new BlockCell(15, -1, 15));
        offer(1, List.of(vertical(handle, 1, 0.0001, 0)));
        offer(2, List.of(vertical(handle, 2, 0.0001, 0)));
        run();
        assertReason(Reason.TOUCHING);
        assertTrue(tracker.latest().sweptTests() <= 4, () -> "idle sweeps " + tracker.latest().sweptTests());

        offer(3, List.of(vertical(handle, 3, 0.0001, -30)));
        offer(4, List.of(vertical(handle, 4, 0.0001, 3)));
        run();
        assertTrue(tracker.latest().counts().containsKey(Reason.MEASURED));
        assertTrue(tracker.latest().sweptTests() >= 256);
    }

    @Test
    void denseMountainSectionKeepsTheReversalInsideTheCandidateBudget() {
        var hull = new java.util.HashMap<BlockCell, BlockTypeId>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                hull.put(new BlockCell(x, 0, z), PLATE);
                hull.put(new BlockCell(x, 1, z), PLATE);
            }
        }
        var handle = world.directory().resolve(world.addShip(frame(0), MASS, hull)).orElseThrow();
        surfaces.demand(handle.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        geometry.broad = true;
        geometry.rock = BlockRegion.between(new BlockCell(0, 3, 0), new BlockCell(15, 8, 15));
        offer(1, List.of(vertical(handle, 1, 0.95, 130)));
        offer(2, List.of(vertical(handle, 2, 0.99, -30)));
        run();
        var counts = tracker.latest().counts();
        assertFalse(counts.containsKey(Reason.BUDGET), counts::toString);
        assertTrue(counts.containsKey(Reason.MEASURED), counts::toString);
        assertTrue(tracker.latest().sweptTests() >= 46 * 46, counts::toString);
    }

    @Test
    void broadUndersideKeepsRealContactsWithinPairBudget() {
        checkUnderside(9, 56);
    }

    @Test
    void fullEndeavourWidthUnderbellyFitsUnchangedBudget() {
        checkUnderside(27, 48);
    }

    @Test
    void wideTransverseContactCanSweepInTheOtherOrder() {
        checkUnderside(48, 27);
    }

    private void checkUnderside(int width, int length) {
        var hull = new java.util.HashMap<BlockCell, BlockTypeId>();
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < length; z++) {
                hull.put(new BlockCell(x, 0, z), PLATE);
            }
        }
        var lower = world.directory().resolve(world.addShip(frame(0), MASS, hull)).orElseThrow();
        var upper = world.directory().resolve(world.addShip(frame(0), MASS, hull)).orElseThrow();
        for (var handle : List.of(lower, upper)) {
            surfaces.demand(handle.ship(), new TickStamp(1));
        }
        surfaces.tick(new TickStamp(1));
        geometry.broad = true;
        offer(1, List.of(vertical(lower, 1, 1, 60), vertical(upper, 1, 2.5, 0)));
        offer(2, List.of(vertical(lower, 2, 1.75, 30), vertical(upper, 2, 2.75, 30)));
        run();
        var counts = tracker.latest().counts();
        assertFalse(counts.containsKey(Reason.BUDGET), counts::toString);
        assertTrue(counts.containsKey(Reason.MEASURED), counts::toString);
        // Each opposed cell and all neighbours touching its edges or corners must still be tested.
        assertTrue(tracker.latest().sweptTests() >= (3 * width - 2) * (3 * length - 2),
                tracker.latest()::toString);
    }

    private CollisionStepRing.Body vertical(ShipHandle handle, long step, double y, double speed) {
        var pose = new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(0, y, 0), Rotation.IDENTITY, 1);
        var state = new ShipKinematics(handle, pose, MASS, INERTIA, new WorldVector(0, speed, 0),
                WorldVector.ZERO, new TickStamp(1), step);
        var sample = new CollisionWitness.Sample(state, ActuatorGeneration.INITIAL, 1, step, step);
        return new CollisionStepRing.Body(sample, 1.0 / 60, false, false, false, false,
                geometry.motionGeneration, Optional.of(new WorldVector(0, -9.80665, 0)));
    }

    @Test
    void collisionNeedsGeometryAndResponse() {
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        run();
        var witness = onlyWitness();
        assertEquals(new WorldVector(-1, 0, 0), witness.normal());
        assertEquals(2, witness.point().x(), 1.0e-8);
        assertEquals(1, witness.bodyA().point().x(), 1.0e-8);
        assertEquals(0.4, witness.stepFraction(), 1.0e-8);
        assertEquals(1, witness.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(2, witness.bodyA().after().kinematics().physTickIndex());
        assertEquals(new CollisionWitness.Terrain(WALL, 1), witness.bodyB());
    }

    @Test
    void aValidatedWitnessIsWhatTheContactMathReads() {
        // Issue #646: A3's kernel solves A2's witness from the witness's own samples and agrees with it.
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        run();
        var witness = onlyWitness();
        var trace = assertInstanceOf(ContactSolution.Solved.class, ContactMath.solve(witness, 0)).trace();
        assertEquals(witness.closingSpeed(), trace.closingSpeed(), 1e-12);
        assertEquals(10, trace.closingSpeed(), 1e-9);
        assertEquals(witness.bodyA().preContactPointVelocity(), trace.bodyA().pointVelocity());
        assertEquals(ContactBody.Kind.FIXED, trace.bodyB().kind());
        assertEquals(0, trace.bodyB().inverseMass());
        assertEquals(witness.normal(), trace.normalBToA());
        assertEquals(witness.bodyA().before().callback(), trace.contactStep());
        assertEquals(100, trace.bodyA().massKg().getAsDouble());
        assertTrue(trace.effectiveNormalMassKg() <= 100);
        // The witness's derived impulse, -10.2 m/s on 100 kg along x, is 1,020 N s on A along the west normal.
        assertEquals(1020, trace.impulseCheck().measuredNormalImpulse().getAsDouble(), 1e-9);
        assertEquals(ContactTrace.ImpulseAgreement.WITHIN_RESTITUTION_RANGE, trace.impulseCheck().agreement());
        double ideal = 0.5 * trace.effectiveNormalMassKg() * 100;
        assertEquals(ideal, trace.ledger().authorizedDissipated(), 1e-9);
        // A witness whose point velocity or closing speed does not follow from its own bodies is refused.
        var body = witness.bodyA();
        var tampered = new CollisionWitness.Body(body.before(), body.beforeResponse(), body.after(),
                body.contactFrame(), body.cell(), body.point(), body.normal(),
                body.preContactPointVelocity().plus(new WorldVector(0, 1, 0)), body.derivedImpulse());
        var wrongVelocity = new CollisionWitness(witness.dimension(), tampered, witness.bodyB(), witness.point(),
                witness.normal(), witness.stepFraction(), witness.closingSpeed(), witness.engineImpulse(),
                witness.confidence(), witness.engine(), witness.provenance(), witness.separationMetres());
        assertEquals(ContactSolution.Refusal.WITNESS_INCONSISTENT, assertInstanceOf(ContactSolution.Refused.class,
                ContactMath.solve(wrongVelocity, 0)).refusal());
        var wrongClosing = new CollisionWitness(witness.dimension(), body, witness.bodyB(), witness.point(),
                witness.normal(), witness.stepFraction(), witness.closingSpeed() + 1, witness.engineImpulse(),
                witness.confidence(), witness.engine(), witness.provenance(), witness.separationMetres());
        assertEquals(ContactSolution.Refusal.WITNESS_INCONSISTENT, assertInstanceOf(ContactSolution.Refused.class,
                ContactMath.solve(wrongClosing, 0)).refusal());
    }

    @Test
    void theContactEpisodeBookReadsTheTrackersWitnessAndPoses() {
        // Issue #647: a real A2 report feeds the A4 book. One pulse of A3's authorized work, then the hull bounces
        // off the wall and the tracker's poses of the watched ship separate the episode.
        var book = new ContactEpisodeBook(1, java.util.Set.of());
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        run();
        var witness = onlyWitness();
        book.observe(tracker.latest(), 2, CollisionConfig.GATES_OFF, key -> true);
        var episode = book.snapshot().open().get(0);
        var trace = assertInstanceOf(ContactSolution.Solved.class, ContactMath.solve(witness, 0)).trace();
        assertEquals(trace.ledger().authorizedJoules().value(), episode.ledger().generated());
        assertTrue(episode.ledger().generated() > 0);
        assertEquals(episode.ledger().generated(),
                episode.ledger().released(dev.voidcraft.model.collision.WorkLedger.ReleaseReason.GATE_OFF),
                "every gate is off in this build: released by name, never pending");
        assertEquals(java.util.Set.of(ship.ship()), book.watched());
        tracker.watch(book.watched());
        offer(3, 0.98, -2);
        offer(4, 0.88, -2);
        offer(5, 0.78, -2);
        offer(6, 0.68, -2);
        run();
        assertEquals(4, tracker.latest().poses().size(), tracker.latest()::toString);
        book.observe(tracker.latest(), 3, CollisionConfig.GATES_OFF, key -> true);
        assertTrue(book.snapshot().open().isEmpty(), book.snapshot()::toString);
        assertEquals(dev.voidcraft.model.collision.EpisodeState.CLOSED, book.snapshot().recent().get(0).state());
        assertEquals(1, book.snapshot().recent().get(0).pulses());
    }

    @Test
    void anOpeningAtTheStartOfADrainRetainsEverySubsequentDeparturePose() {
        var book = new ContactEpisodeBook(1, java.util.Set.of());
        offer(1, 0.8, 10);
        run();
        offer(2, 0.99, -4);
        offer(3, 0.79, -4);
        offer(4, 0.59, -4);
        offer(5, 0.39, -4);
        run();
        assertEquals(10, onlyWitness().closingSpeed(), 1e-6);
        book.observe(tracker.latest(), 2, CollisionConfig.GATES_OFF, key -> true);
        assertTrue(book.snapshot().open().isEmpty(), "the opening hid three retreat steps in the same drain");
        assertEquals(1, book.snapshot().recent().size());
    }

    @Test
    void responseCanArriveAtTheFollowingStepAfterFirstContact() {
        offer(1, 0.8, 10);
        offer(2, 1.3, 10);
        run();
        assertReason(Reason.NO_RESPONSE);
        offer(3, 1.25, -1);
        run();
        var witness = onlyWitness();
        assertEquals(1, witness.bodyA().before().kinematics().physTickIndex());
        assertEquals(2, witness.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(3, witness.bodyA().after().kinematics().physTickIndex());
        assertEquals(2, witness.point().x(), 1.0e-8);
    }

    @Test
    void responseWithoutAReachedContactIsRefused() {
        offer(1, 0.8, 10);
        offer(2, 0.75, -0.2);
        run();
        assertReason(Reason.UNREACHED_GEOMETRY);
    }

    @Test
    void delayedResponseCannotRescueAnUnreachedContact() {
        offer(1, 0.8, 10);
        offer(2, 0.75, 10);
        run();
        assertReason(Reason.UNREACHED_GEOMETRY);
        offer(3, 0.72, -0.2);
        run();
        assertReason(Reason.UNREACHED_GEOMETRY);
    }

    @Test
    void holdingUpAnIdleKeelDoesNotRescanTheWholeHullButSlidingWakesIt() {
        geometry.floor = true;
        offer(1, List.of(slideBody(1, 0, 0, 9.80665)));
        offer(2, List.of(slideBody(2, 0, 0, 9.80665)));
        run();
        assertReason(Reason.TOUCHING);
        assertTrue(tracker.latest().cellsRead() > 0);
        offer(3, List.of(slideBody(3, 0, 0, 9.80665)));
        run();
        assertReason(Reason.TOUCHING);
        assertEquals(0, tracker.latest().sweptTests());
        assertEquals(0, tracker.latest().cellsRead());
        offer(4, List.of(slideBody(4, 0, 10, 9.80665)));
        run();
        assertTrue(tracker.latest().cellsRead() > 0);
        offer(5, List.of(slideBody(5, 0.5, 9.8, 9.80665)));
        run();
        assertTrue(tracker.latest().counts().containsKey(Reason.SLIDING));
    }

    @Test
    void removingSupportInvalidatesTheQuietKeel() {
        geometry.floor = true;
        offer(1, List.of(slideBody(1, 0, 0, 9.80665)));
        offer(2, List.of(slideBody(2, 0, 0, 9.80665)));
        run();
        assertReason(Reason.TOUCHING);
        geometry.floor = false;
        offer(3, List.of(slideBody(3, 0, 0, 9.80665)));
        run();
        assertFalse(tracker.latest().counts().containsKey(Reason.TOUCHING));
    }

    @Test
    void crossingAFloorSeamBeforeReachingARaisedRockCannotHideTheImpact() {
        // The keel crosses x=1 along its supporting floor before hitting a step at x=2.
        geometry.floor = true;
        geometry.step = true;
        assertRockImpact();
    }

    @Test
    void aRaisedRockIsAlsoMeasuredWhenItsSectionComesAfterTheFloor() {
        geometry.floor = true;
        geometry.step = true;
        geometry.floorFirst = true;
        assertRockImpact();
    }

    private void assertRockImpact() {
        offer(1, List.of(slideBody(1, -.5, 40, 9.80665)));
        offer(2, List.of(slideBody(2, 1, 0, 9.80665)));
        run();
        var hit = onlyWitness();
        assertEquals(40, hit.closingSpeed(), 1e-6);
        assertEquals(WALL, ((CollisionWitness.Terrain) hit.bodyB()).cell());
        assertEquals(0.75, hit.stepFraction(), 1e-6);
    }

    @Test
    void crossingRepeatedFloorSeamsDoesNotTurnAHorizontalSlideIntoARam() {
        geometry.floor = true;
        offer(1, List.of(slideBody(1, -.5, 40, 9.80665)));
        offer(2, List.of(slideBody(2, 1.5, 39.9, 9.80665)));
        run();
        assertTrue(tracker.latest().counts().containsKey(Reason.SLIDING), tracker.latest()::toString);
        assertEquals(new WorldVector(0, 1, 0), onlyWitness().normal());
    }

    @Test
    void aHullSlidingOnTheGroundIsWitnessedFromItsSlipAndSupport() {
        // Issue #676 (C9): the keel rests a centimetre into a floor and slides along it at 10 m/s. No cell newly meets
        // the ground, so only the standing overlap is seen; the ground holding her up makes it a slide.
        geometry.floor = true;
        double g = 9.80665;
        offer(1, List.of(slideBody(1, 0, 10, g)));
        offer(2, List.of(slideBody(2, 0.5, 9.8, g)));
        run();
        assertTrue(tracker.latest().counts().containsKey(Reason.SLIDING), tracker.latest()::toString);
        var witness = onlyWitness();
        assertEquals(new WorldVector(0, 1, 0), witness.normal());
        assertEquals(CollisionWitness.Geometry.TERRAIN, witness.bodyB().geometry());
        assertEquals(10, witness.bodyA().preContactPointVelocity().x(), 1e-9);
        assertEquals(100 * g * 0.05, witness.bodyA().derivedImpulse().orElseThrow().y(), 1e-6);
        var measured = dev.voidcraft.domain.collision.SlideMeasure.of(witness);
        assertTrue(measured.work(dev.voidcraft.domain.collision.SlideMeasure.NOMINAL_FRICTION) > 0, measured::toString);
    }

    @Test
    void twoHullsSlidingFlankToFlankAreWitnessedFromTheirSlipAndSeparatingResponse() {
        // Issue #676 (C9): A runs along +z at 10 m/s with her +x flank two centimetres into B's -x flank; the engine
        // pushes them apart by 0.1 m/s each over the step.
        var other = world.directory().resolve(world.addShip(pairFrame(0.98, 0), MASS, Map.of(HULL, PLATE)))
                .orElseThrow();
        surfaces.demand(other.ship(), new TickStamp(1));
        surfaces.tick(new TickStamp(1));
        offer(1, List.of(pairBody(ship, 1, 0, 0, 10, 0), pairBody(other, 1, 0.98, 0, 0, 0)));
        offer(2, List.of(pairBody(ship, 2, 0, 0.5, 10, -0.1), pairBody(other, 2, 0.98, 0, 0, 0.1)));
        run();
        assertTrue(tracker.latest().counts().containsKey(Reason.SLIDING), tracker.latest()::toString);
        var witness = onlyWitness();
        assertEquals(new WorldVector(-1, 0, 0), witness.normal());
        assertInstanceOf(CollisionWitness.Body.class, witness.bodyB());
        var measured = dev.voidcraft.domain.collision.SlideMeasure.of(witness);
        assertEquals(10, measured.slipSpeed(), 1e-9);
        assertTrue(measured.normalForceNewtons() > 0, measured::toString);
    }

    private static ShipFrame pairFrame(double x, double z) {
        return new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(x, 0, z), Rotation.IDENTITY, 1);
    }

    /** A body at {@code (x, 0, z)} moving at {@code vz} along z, whose x velocity is {@code vx} after its step. */
    private CollisionStepRing.Body pairBody(ShipHandle handle, long step, double x, double z, double vz, double vx) {
        var kinematics = new ShipKinematics(handle, pairFrame(x, z), MASS, INERTIA, new WorldVector(vx, 0, vz),
                WorldVector.ZERO, new TickStamp(1), step);
        var sample = new CollisionWitness.Sample(kinematics, ActuatorGeneration.INITIAL, 1, step, step);
        return new CollisionStepRing.Body(sample, 0.05, false, false, false, false, geometry.motionGeneration,
                Optional.of(WorldVector.ZERO));
    }

    @Test
    void adjacentStepsShareTheSameResidentFloorScanOnlyUntilTheEndOfDiscovery() {
        geometry.floor = true;
        for (int i = 1; i <= 4; i++) {
            offer(i, List.of(slideBody(i, i * 0.1, 2, 9.80665)));
        }
        run();
        assertEquals(1, geometry.shoulderReads);
        assertTrue(tracker.latest().counts().containsKey(Reason.SLIDING));
        assertTrue(tracker.latest().cellsRead() >= 6);
        offer(5, List.of(slideBody(5, 0.5, 2, 9.80665)));
        run();
        assertEquals(2, geometry.shoulderReads);
    }

    @Test
    void onlyTheTerrainInsideTheHullsSweptBoxIsRead() {
        // Issue #651: a large hull over a 16^3 section read the whole section and spent the tick's query budget on
        // air and ground she could never reach, so a real Endeavour's drop reported BUDGET and crushed nothing. A
        // section of a million cells now costs only the few cells under her keel.
        geometry.floor = true;
        geometry.wideSection = true;
        double g = 9.80665;
        offer(1, List.of(slideBody(1, 0, 10, g)));
        offer(2, List.of(slideBody(2, 0.5, 9.8, g)));
        run();
        assertFalse(tracker.latest().counts().containsKey(Reason.BUDGET), tracker.latest()::toString);
        assertTrue(tracker.latest().counts().containsKey(Reason.SLIDING), tracker.latest()::toString);
    }

    @Test
    void aHullOnTheGroundThatIsNotHeldUpIsNoSlide() {
        // No gravity known, no velocity lost: nothing measurably held her up, so the overlap stays unexplained.
        geometry.floor = true;
        offer(1, List.of(slideBody(1, 0, 10, 0)));
        offer(2, List.of(slideBody(2, 0.5, 10, 0)));
        run();
        assertReason(Reason.INITIAL_OVERLAP);
    }

    /** A body a centimetre into the floor at {@code x}, moving at {@code vx}, under {@code gravity} m/s^2. */
    private CollisionStepRing.Body slideBody(long step, double x, double vx, double gravity) {
        var frame = new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(x, -0.01, 0), Rotation.IDENTITY, 1);
        var kinematics = new ShipKinematics(ship, frame, MASS, INERTIA, new WorldVector(vx, 0, 0),
                WorldVector.ZERO, new TickStamp(1), step);
        var sample = new CollisionWitness.Sample(kinematics, ActuatorGeneration.INITIAL, 1, step, step);
        return new CollisionStepRing.Body(sample, 0.05, false, false, false, false, geometry.motionGeneration,
                Optional.of(new WorldVector(0, -gravity, 0)));
    }

    @Test
    void anOverlapAtTheSternCannotSuppressAParallelBowImpact() {
        // Ridge flight 6, callback 39104. The first overlap was about 39 m behind
        // the new snow-face contact. Both normals pointed against forward motion.
        var hull = Map.of(HULL, PLATE, new BlockCell(-4, 0, 3), PLATE);
        var other = world.directory().resolve(world.addShip(frame(.8), MASS, hull)).orElseThrow();
        surfaces.demand(other.ship(), new TickStamp(2));
        surfaces.tick(new TickStamp(2));
        geometry.broad = true;
        geometry.stern = new BlockCell(-3, 0, 3);
        offer(1, List.of(body(other, 1, .8, 135)));
        offer(2, List.of(body(other, 2, .99, -24)));
        run();
        var hit = onlyWitness();
        assertEquals(135, hit.closingSpeed(), 1e-6);
        assertEquals(HULL, hit.bodyA().cell());
        assertEquals(WALL, ((CollisionWitness.Terrain) hit.bodyB()).cell());
    }

    @Test
    void anEmbeddedLeadingSweepCannotHideADistinctLoadedColumnLaterInTheStep() {
        // Ridge 13, 131.93 m/s. The first sweep was from a cell already in the terrain.
        embeddedLead(3.1, 99);
        var hit = onlyWitness();
        assertEquals(new BlockCell(0, 0, 4), hit.bodyA().cell());
        assertEquals(geometry.stern, ((CollisionWitness.Terrain) hit.bodyB()).cell());
        assertEquals(132, hit.closingSpeed(), 1e-6);
    }

    @Test
    void twoEmbeddedLeadingCellsCannotSuppressTheIndependentContact() {
        geometry.parallelBacking = true;
        embeddedLead(3.1, 99);
        assertEquals(geometry.stern, ((CollisionWitness.Terrain) onlyWitness().bodyB()).cell());
    }

    @Test
    void anEmbeddedLeadAndAnUnreachedSecondFaceDoNotProveContact() {
        embeddedLead(2.5, 99);
        assertReason(Reason.INITIAL_OVERLAP);
    }

    @Test
    void anEmbeddedLeadAndAnUnresistedSecondFaceDoNotProveContact() {
        embeddedLead(3.5, 132);
        assertReason(Reason.INITIAL_OVERLAP);
    }

    @Test
    void anAlternativeColumnCannotBypassALoadFreeze() {
        embeddedLead(3.1, 99, true);
        assertReason(Reason.LOAD_FREEZE);
    }

    private void embeddedLead(double end, double speed) {
        embeddedLead(end, speed, false);
    }

    private void embeddedLead(double end, double speed, boolean frozen) {
        var hull = new java.util.HashMap<>(Map.of(HULL, PLATE, new BlockCell(0, 0, 4), PLATE));
        if (geometry.parallelBacking) { hull.put(new BlockCell(0, 0, -1), PLATE); }
        var other = world.directory().resolve(world.addShip(frame(1.3), MASS, hull)).orElseThrow();
        surfaces.demand(other.ship(), new TickStamp(2));
        surfaces.tick(new TickStamp(2));
        geometry.broad = true;
        geometry.stern = new BlockCell(4, 0, 4);
        geometry.backing = 3;
        offer(1, List.of(body(other, 1, 1.3, 132)));
        var after = body(other, 2, end, speed);
        offer(2, List.of(new CollisionStepRing.Body(after.sample(), after.deltaSeconds(), after.fixed(),
                after.sleeping(), frozen, after.unmodelledForces(), after.motionGeneration(),
                after.knownLinearAcceleration())));
        run();
    }

    @Test
    void alreadyEmbeddedCellCannotCreateAnImpactWithItsBacking() {
        geometry.backing = 3;
        offer(1, 1.3, 15);
        offer(2, 1.99, -1);
        run();
        assertReason(Reason.INITIAL_OVERLAP);
    }

    @Test
    void initialOverlapAndLostResidencyCannotProduceAWitness() {
        offer(1, 1.3, 10);
        offer(2, 1.25, -1);
        run();
        assertReason(Reason.INITIAL_OVERLAP);
        geometry.resident = false;
        offer(3, 1.2, -1);
        run();
        assertReason(Reason.UNLOADED);
    }

    @Test
    void distantOverspeedShipDoesNotQuarantineAnUnrelatedWallContact() {
        var distant = world.addShip(frame(1000), MASS, Map.of(HULL, PLATE));
        ShipHandle distantHandle = world.directory().resolve(distant).orElseThrow();
        offer(1, List.of(body(ship, 1, 0.8, 10), body(distantHandle, 1, 1000, 350)));
        offer(2, List.of(body(ship, 2, 0.99, -0.2), body(distantHandle, 2, 1017.5, 350)));
        run();
        assertTrue(tracker.latest().counts().containsKey(Reason.OUT_OF_ENVELOPE));
        assertEquals(ship, onlyWitness().bodyA().before().kinematics().ship());
    }

    @Test
    void anObservedRemovalCannotGrantTeleportRecoveryForTheNextStrike() {
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        geometry.removalsOnly = true;
        geometry.motionGeneration += 2;
        run();
        var book = new ContactEpisodeBook(1, java.util.Set.of());
        book.observe(tracker.latest(), 2, CollisionConfig.DEFAULTS, ignored -> true);
        assertTrue(book.authorizations().isEmpty(), "removing a block granted recovery against every body");
        assertTrue(tracker.latest().results().stream().noneMatch(row -> row.witness().isPresent()));
        assertFalse(tracker.latest().counts().containsKey(Reason.TELEPORTED));
        assertReason(Reason.HULL_REMOVED);
    }

    @Test
    void aConfirmedRemovalDuringTheStepStillFencesTheWitnessWithoutGrantingRecovery() {
        offer(1, 0.8, 10);
        geometry.removalsOnly = true;
        geometry.motionGeneration++;
        offer(2, 0.99, -0.2);
        run();
        assertReason(Reason.HULL_REMOVED);
        assertFalse(tracker.latest().counts().containsKey(Reason.TELEPORTED));
    }

    @Test
    void aCutAboveTheFloorCannotHideAnUnchangedKeelEntryBeforeBraking() {
        crossing(new BlockCell(3, 2, 0), -30.163444);
        var hit = onlyWitness();
        assertEquals(HULL, hit.bodyA().cell());
        assertEquals(2, hit.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(3, hit.bodyA().after().kinematics().physTickIndex());
    }

    @Test
    void aRemovedCellSweepingTheFloorMayHaveCausedTheResponse() {
        crossing(new BlockCell(3, 0, 0), -30.163444);
        assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
    }

    @Test
    void aReactionDuringTheCutCannotBeAttributedToEitherLayout() {
        crossing(new BlockCell(3, 2, 0), -15);
        assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
    }

    @Test
    void aCutAlreadyInProgressAtCaptureCannotAuthorizeANewEntry() {
        crossing(new BlockCell(3, 2, 0), -30.163444, 1);
        assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
    }

    private void crossing(BlockCell cut, double speed) {
        crossing(cut, speed, 2);
    }

    private void crossing(BlockCell cut, double speed, long firstWrite) {
        tracker.watch(java.util.Set.of(ship.ship()));
        geometry.floor = true;
        offer(1, List.of(vertical(ship, 1, 0.3, -30)));
        geometry.removalsOnly = true;
        geometry.motionGeneration++;
        geometry.removed = List.of(cut);
        geometry.removalStart = firstWrite;
        offer(2, List.of(vertical(ship, 2, -0.2, speed)));
        offer(3, List.of(vertical(ship, 3, -0.16, 3)));
        run();
    }

    @Test
    void aKeelEntryAndItsNextStepResponseCanBothPrecedeADistantCut() {
        delayedKeel(new BlockCell(3, 2, 0), 4);
        var hit = onlyWitness();
        assertEquals(30, hit.closingSpeed(), 1e-6);
        assertEquals(2, hit.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(3, hit.bodyA().after().kinematics().physTickIndex());
    }

    @Test
    void aCutBeforeTheResponseCannotUseAnEarlierKeelEntry() {
        delayedKeel(new BlockCell(3, 2, 0), 3);
        assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
    }

    @Test
    void aRemovedNeighbourCannotCarryAProvisionalKeelImpact() {
        delayedKeel(new BlockCell(1, 0, 0), 4);
        assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
    }

    private void delayedKeel(BlockCell cut, long firstWrite) {
        tracker.watch(java.util.Set.of(ship.ship()));
        geometry.floor = true;
        offer(1, List.of(vertical(ship, 1, 0.3, -30)));
        offer(2, List.of(vertical(ship, 2, -0.2, -30.163444)));
        offer(3, List.of(vertical(ship, 3, -0.16, 3)));
        geometry.removalsOnly = true;
        geometry.motionGeneration++;
        geometry.removed = List.of(cut);
        geometry.removalStart = firstWrite;
        run();
    }

    @Test
    void aSecondKeelStrikeSampledBeforeAnUnrelatedCutSurvivesDelayedIngestion() {
        delayedFall(new BlockCell(3, 2, 0), 3);
        assertEquals(new WorldVector(0, 1, 0), onlyWitness().normal());
        assertEquals(HULL, onlyWitness().bodyA().cell());
    }

    @Test
    void aConcurrentCutCannotRecoverTheFall() {
        delayedFall(new BlockCell(3, 2, 0), 2);
        assertReason(Reason.HULL_REMOVED);
    }

    @Test
    void aRemovedKeelCannotAuthorizeItsBacking() {
        delayedFall(new BlockCell(0, -1, 0), 3);
        assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
    }

    @Test
    void aNearbyShipPreventsAttributingTheReactionToTheFloorAfterACut() {
        var target = world.directory().resolve(world.addShip(frame(0), MASS, Map.of(HULL, PLATE))).orElseThrow();
        tracker.watch(java.util.Set.of(ship.ship()));
        geometry.floor = true;
        offer(1, List.of(vertical(ship, 1, 0.3, -30), vertical(target, 1, 0, 0)));
        offer(2, List.of(vertical(ship, 2, 0.001, 3), vertical(target, 2, 0, 0)));
        geometry.removalsOnly = true;
        geometry.motionGeneration++;
        geometry.removed = List.of(new BlockCell(3, 2, 0));
        run();
        assertTrue(tracker.latest().results().stream().noneMatch(r -> r.witness().isPresent()));
    }

    @Test
    void aCellThatIsOccupiedAgainCannotBeReplayedAsAnOldCut() {
        delayedFall(HULL, 3);
        assertReason(Reason.HULL_REMOVED);
    }

    private void delayedFall(BlockCell removed, long firstWrite) {
        tracker.watch(java.util.Set.of(ship.ship()));
        geometry.floor = true;
        offer(1, List.of(vertical(ship, 1, 0.3, -30)));
        offer(2, List.of(vertical(ship, 2, 0.001, 3)));
        geometry.removalsOnly = true;
        geometry.motionGeneration++;
        geometry.removed = List.of(removed);
        geometry.removalStart = firstWrite;
        run();
    }

    @Test
    void removalsCannotConcealAPoseJump() {
        offer(1, 0.8, 10);
        offer(2, 18, -0.2);
        geometry.removalsOnly = true;
        geometry.motionGeneration++;
        offer(3, 18, -0.2);
        run();
        assertReason(Reason.TELEPORTED);
    }

    @Test
    void confirmedRemovalsPreserveSeparationBeforeTheSecondGroundResponse() {
        checkSeparationDuringRemoval(false);
    }

    @Test
    void ringOverrunCannotInventMissingSeparationDuringRemovals() {
        checkSeparationDuringRemoval(true);
    }

    private void checkSeparationDuringRemoval(boolean overrun) {
        var book = new ContactEpisodeBook(1, java.util.Set.of());
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        run();
        book.observe(tracker.latest(), 2, CollisionConfig.DEFAULTS, key -> true);
        tracker.watch(book.watched());
        offer(3, 0.88, -2);
        offer(4, 0.78, -2);
        offer(5, 0.68, 15);
        geometry.removalsOnly = true;
        geometry.motionGeneration++;
        offer(6, 0.8, 15);
        if (!overrun) {
            run();
            assertReason(Reason.HULL_REMOVED);
            assertEquals(0, tracker.latest().ringDropped());
            book.observe(tracker.latest(), 3, CollisionConfig.DEFAULTS, key -> true);
        }
        offer(7, 0.99, -0.2);
        run();
        assertEquals(1, tracker.latest().results().stream().filter(r -> r.witness().isPresent()).count());
        book.observe(tracker.latest(), 3, CollisionConfig.DEFAULTS, key -> true);
        var episodes = book.snapshot().open();
        if (overrun) {
            assertEquals(1, tracker.latest().ringDropped());
            assertEquals(1, episodes.size());
            assertEquals(1, episodes.get(0).continuing());
            return;
        }
        assertEquals(2, episodes.size(), "loss of separation folded the second strike into the first");
        assertTrue(episodes.stream().anyMatch(e -> e.separated() && e.first().callback() == 2));
        var next = episodes.stream().filter(e -> !e.separated()).findFirst().orElseThrow();
        assertEquals(7, next.first().callback());
        assertEquals(1, next.pulses());
        assertTrue(next.ledger().generated() > 0);
        book.observe(tracker.latest(), 4, CollisionConfig.DEFAULTS, key -> true);
        assertEquals(2, book.snapshot().open().size(), "replaying a report cannot add another strike");
    }

    @Test
    void wholeHullClearanceUsesTheActualPostImpactPose() {
        tracker.watch(java.util.Set.of(ship.ship()));
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        run();
        var pose = tracker.latest().poses().get(0);
        var hull = pose.hull().orElseThrow();
        assertEquals(0.99, hull.min().x(), 0.00001);
        assertEquals(1.99, hull.max().x(), 0.00001);
    }

    @Test
    void unknownEditOrJumpCannotProvideSeparationPoses() {
        tracker.watch(java.util.Set.of(ship.ship()));
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        geometry.motionGeneration++;
        run();
        assertTrue(tracker.latest().poses().isEmpty());
        geometry.removalsOnly = true;
        offer(3, 18, -1);
        geometry.motionGeneration++;
        run();
        assertTrue(tracker.latest().poses().isEmpty());
    }

    @Test
    void lateMotionGenerationAndStaleActuatorsFailClosed() {
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        geometry.motionGeneration++;
        run();
        assertReason(Reason.TELEPORTED);
        generation = generation.next();
        offer(3, 0.98, -0.2);
        run();
        assertReason(Reason.STALE_FRAME);
    }

    @Test
    void aStallCannotHideAFreshMountainResponseInsideTheSurvivingWindow() {
        for (int i = 1; i < 8; i++) { offer(i, -20, 0); }
        offer(8, .8, 130);
        offer(9, .99, -1);
        run();
        assertEquals(5, tracker.latest().ringDropped());
        assertEquals(130, onlyWitness().closingSpeed(), 1e-6);
        run();
        assertTrue(tracker.latest().results().isEmpty());
    }

    @Test
    void aMissingBodyBatchDoesNotJoinAnEarlierApproachToALaterRebound() {
        offer(1, .8, 130);
        run();
        ring.producer().refuseStep();
        offer(2, .99, -1);
        run();
        assertReason(Reason.OVERRUN);
    }

    @Test
    void dimensionStepGapAndOverflowEraseContinuity() {
        offer(1, 0.8, 10);
        run();
        offer(3, 0.99, -0.2);
        run();
        assertReason(Reason.STEP_GAP);
        for (int i = 4; i <= 10; i++) {
            offer(i, 0.99, 0);
        }
        run();
        assertEquals(3, tracker.latest().ringDropped());
        assertReason(Reason.OVERRUN);
    }

    private void assertReason(Reason reason) {
        assertTrue(tracker.latest().counts().containsKey(reason), tracker.latest()::toString);
        assertTrue(tracker.latest().results().stream()
                .noneMatch(row -> row.classification() == Classification.VALIDATED));
    }

    private CollisionWitness onlyWitness() {
        var witnesses = tracker.latest().results().stream().flatMap(row -> row.witness().stream()).toList();
        assertEquals(1, witnesses.size(), tracker.latest()::toString);
        return witnesses.get(0);
    }

    @Test
    void flyingPastTheEdgeOfACliffClearsTheOldTerrainEpisode() {
        flyPastCliff(true, 5);
    }

    @Test
    void missingTerrainCannotProveClearancePastACliff() {
        flyPastCliff(false, 5);
    }

    @Test
    void skimmingOneCentimetreFromTheWallIsNotARelease() {
        flyPastCliff(true, .5);
    }

    private void flyPastCliff(boolean loaded, double speed) {
        var book = new ContactEpisodeBook(1, java.util.Set.of());
        offer(1, List.of(pairBody(ship, 1, .8, 0, speed, 10)));
        offer(2, List.of(pairBody(ship, 2, .99, .05 * speed, speed, 0)));
        run();
        onlyWitness();
        book.observe(tracker.latest(), 2, CollisionConfig.DEFAULTS, key -> true);
        tracker.watch(book.watched());
        geometry.resident = loaded;
        // Only one centimetre of normal clearance. The hull moves tangentially beyond
        // the finite wall and keeps flying. No point on the old plane can prove that.
        for (int step = 3; step <= 12; step++) {
            offer(step, List.of(pairBody(ship, step, .99, .05 * speed * (step - 1), speed, 0)));
            run();
            book.observe(tracker.latest(), step, CollisionConfig.DEFAULTS, key -> true);
            if (step <= 7 || !loaded) { assertFalse(book.snapshot().open().get(0).separated()); }
        }
        var opening = book.snapshot().open().get(0);
        assertEquals(loaded && speed == 5, opening.separated(), "a distant wall cannot hold a flying ship");
        assertEquals(1, opening.pulses());
    }

    private static ShipFrame frame(double x) {
        return new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(x, 0, 0), Rotation.IDENTITY, 1);
    }

    private void offer(long step, double x, double vx) {
        offer(step, List.of(body(ship, step, x, vx)));
    }

    private void offer(long step, List<CollisionStepRing.Body> bodies) {
        ring.producer().offer(new CollisionStepRing.Step(SPACE, step, step, step, bodies,
                new CollisionWitness.Engine("fake", "test"), 0));
    }

    private CollisionStepRing.Body body(ShipHandle handle, long step, double x, double vx) {
        var kinematics = new ShipKinematics(handle, frame(x), MASS, INERTIA, new WorldVector(vx, 0, 0),
                WorldVector.ZERO, new TickStamp(1), step);
        var sample = new CollisionWitness.Sample(kinematics, ActuatorGeneration.INITIAL, 1, step, step);
        return new CollisionStepRing.Body(sample, 0.05, false, false, false, false, geometry.motionGeneration,
                Optional.of(WorldVector.ZERO));
    }

    private void run() {
        tracker.ingest();
        tracker.discover(new TickStamp(2), CollisionConfig.GATES_OFF, 11);
    }

    private static final class Geometry implements CollisionGeometryPort {
        private boolean resident = true;
        /** Issue #676 (C9): a floor of full cells at y = -1 under the hull, x from -4 to 4. */
        private boolean floor;
        private boolean broad;
        private BlockRegion rock;
        private boolean step;
        private boolean floorFirst;
        private boolean ridge;
        private int voidAt = -1;
        private int backing = -1;
        private boolean parallelBacking;
        private BlockCell stern;
        /** Issue #651: the floor's section reported as a region far larger than the per-tick query budget. */
        private boolean wideSection;
        private int shoulderReads;
        private long motionGeneration = 1;
        private boolean removalsOnly;
        private List<BlockCell> removed = List.of();
        private long removalStart = 3;

        public List<BlockCell> removedFullCells(ShipHandle handle, long generation, long captured) {
            return captured < removalStart && generation == motionGeneration - 1 ? removed : List.of();
        }

        @Override
        public boolean onlyHullRemovalsSince(ShipHandle handle, long generation) {
            return removalsOnly && generation < motionGeneration;
        }

        @Override
        public ShipResult<List<BlockRegion>> terrainSections(DimensionKey dimension, BlockRegion query, int limit) {
            if (stern != null) {
                var ridge = backing < 1 ? BlockRegion.of(WALL)
                        : BlockRegion.between(WALL, new BlockCell(backing, 0, 0));
                if (parallelBacking) { ridge = BlockRegion.between(new BlockCell(2, 0, -1), ridge.max()); }
                return ShipResult.of(List.of(BlockRegion.of(stern), ridge));
            }
            if (rock != null) { return ShipResult.of(List.of(rock)); }
            if (!resident) {
                return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
            }
            if (floor && wideSection) {
                return ShipResult.of(List.of(BlockRegion.between(new BlockCell(-64, -64, -64),
                        new BlockCell(63, -1, 63))));
            }
            if (floor) {
                var surface = BlockRegion.between(new BlockCell(-4, -1, 0), new BlockCell(4, -1, 0));
                if (!step) { return ShipResult.of(List.of(surface)); }
                var rock = BlockRegion.of(WALL);
                return ShipResult.of(floorFirst ? List.of(surface, rock) : List.of(rock, surface));
            }
            if (ridge) {
                return ShipResult.of(List.of(BlockRegion.between(WALL, new BlockCell(27, 0, 0))));
            }
            if (backing > 0) {
                return ShipResult.of(List.of(BlockRegion.between(WALL, new BlockCell(backing, 0, 0))));
            }
            return ShipResult.of(query.contains(WALL) ? List.of(BlockRegion.of(WALL)) : List.of());
        }

        @Override
        public Cell terrainCell(DimensionKey dimension, BlockCell cell) {
            if (cell.equals(new BlockCell(1, -1, 0))) { shoulderReads++; }
            if (rock != null && rock.contains(cell)) { return new Cell(Shape.FULL_CELL, 1); }
            boolean ground = floor && cell.y() == -1 && cell.z() == 0 && Math.abs(cell.x()) <= 4;
            if (ridge && cell.y() == 0 && cell.z() == 0 && cell.x() >= 2 && cell.x() <= 27) {
                return new Cell(cell.x() == voidAt ? Shape.EMPTY : Shape.FULL_CELL, 1);
            }
            if (parallelBacking && cell.y() == 0 && cell.z() == -1 && (cell.x() == 2 || cell.x() == 3)) {
                return new Cell(Shape.FULL_CELL, 1);
            }
            if (cell.equals(stern)) { return new Cell(Shape.FULL_CELL, 1); }
            boolean backed = backing > 0 && cell.equals(new BlockCell(backing, 0, 0));
            return new Cell(cell.equals(WALL) || backed || ground ? Shape.FULL_CELL : Shape.EMPTY, 1);
        }

        @Override
        public long motionGeneration(ShipHandle handle) {
            return motionGeneration;
        }

        @Override
        public Cell hullCell(ShipHandle handle, BlockCell cell) {
            return new Cell(broad || cell.equals(HULL) ? Shape.FULL_CELL : Shape.EMPTY, 2);
        }
    }
}
