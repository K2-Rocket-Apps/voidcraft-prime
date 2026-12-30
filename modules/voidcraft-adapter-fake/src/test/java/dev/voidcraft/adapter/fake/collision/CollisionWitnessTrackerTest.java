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
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Result;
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
import java.util.ArrayList;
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
    void aTerrainColumnIsReadOnlyUpToItsHighestBlock() {
        // A section that holds one tall block (a drydock pylon) was read to its height in every column, every physics
        // step. Above a column's highest block there is only air, so it is read no further, and nothing else changes.
        CollisionWitnessTrackerTest whole = new CollisionWitnessTrackerTest();
        whole.slideOverComb(false);
        CollisionWitnessTrackerTest clipped = new CollisionWitnessTrackerTest();
        clipped.slideOverComb(true);

        assertEquals(9, whole.geometry.visited.size(), whole.geometry.visited::toString);
        assertEquals(List.of(new BlockCell(0, -1, 0)), clipped.geometry.visited);
        assertEquals(whole.geometry.visited.stream().filter(cell -> cell.y() <= Geometry.combTop(cell.x(), cell.z()))
                .toList(), clipped.geometry.visited);
        assertEquals(whole.tracker.latest().counts(), clipped.tracker.latest().counts());
        assertEquals(whole.tracker.latest().results().stream().map(Result::classification).toList(),
                clipped.tracker.latest().results().stream().map(Result::classification).toList());
        assertEquals(whole.tracker.latest().cellsRead(), clipped.tracker.latest().cellsRead(), "the same budget");
    }

    @Test
    void anAreasColumnTopsAreAskedForOnceAndNotColumnByColumn() {
        // Each area read is within one chunk, and the adapter found that chunk for each of its columns: 256 lookups and
        // shipyard checks where one does. The tops are asked for an area at a time, and the answer is the same.
        CollisionWitnessTrackerTest clipped = new CollisionWitnessTrackerTest();
        clipped.slideOverComb(true);

        assertEquals(0, clipped.geometry.columnTopCalls, "no column is asked for alone");
        assertTrue(clipped.geometry.areaTopCalls > 0);
        assertEquals(List.of(new BlockCell(0, -1, 0)), clipped.geometry.visited);
    }

    private void slideOverComb(boolean columnTops) {
        geometry.comb = true;
        geometry.columnTops = columnTops;
        double g = 9.80665;
        offer(1, List.of(slideBody(1, 0, 10, g)));
        offer(2, List.of(slideBody(2, 0.5, 9.8, g)));
        run();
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
        /** Issue #651: the floor's section reported as a region far larger than the per-tick query budget. */
        private boolean wideSection;
        private long motionGeneration = 1;
        /** Solid cells only at y = -1, z = 0 and even x from -4 to 4, in a section from y = -16 to -1. */
        private boolean comb;
        private boolean columnTops;
        private final List<BlockCell> visited = new ArrayList<>();

        private static int combTop(int x, int z) {
            return z == 0 && Math.abs(x) <= 4 && x % 2 == 0 ? -1 : Integer.MIN_VALUE;
        }

        private int columnTopCalls;
        private int areaTopCalls;

        @Override
        public int terrainColumnTop(DimensionKey dimension, int x, int z) {
            columnTopCalls++;
            return comb && columnTops ? combTop(x, z) : Integer.MAX_VALUE;
        }

        @Override
        public void terrainColumnTops(DimensionKey dimension, BlockRegion columns, int[] tops) {
            areaTopCalls++;
            int width = columns.max().z() - columns.min().z() + 1;
            for (int x = columns.min().x(); x <= columns.max().x(); x++) {
                for (int z = columns.min().z(); z <= columns.max().z(); z++) {
                    tops[(x - columns.min().x()) * width + z - columns.min().z()] =
                            comb && columnTops ? combTop(x, z) : Integer.MAX_VALUE;
                }
            }
        }

        @Override
        public ShipResult<List<BlockRegion>> terrainSections(DimensionKey dimension, BlockRegion query, int limit) {
            if (!resident) {
                return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
            }
            if (rock != null) { return ShipResult.of(List.of(rock)); }
            if (comb) {
                return ShipResult.of(List.of(BlockRegion.between(new BlockCell(-8, -16, -8),
                        new BlockCell(7, -1, 7))));
            }
            if (floor && wideSection) {
                return ShipResult.of(List.of(BlockRegion.between(new BlockCell(-64, -64, -64),
                        new BlockCell(63, -1, 63))));
            }
            if (floor) {
                return ShipResult.of(List.of(BlockRegion.between(new BlockCell(-4, -1, 0), new BlockCell(4, -1, 0))));
            }
            return ShipResult.of(query.contains(WALL) ? List.of(BlockRegion.of(WALL)) : List.of());
        }

        @Override
        public Cell terrainCell(DimensionKey dimension, BlockCell cell) {
            visited.add(cell);
            if (comb) {
                return new Cell(cell.y() <= combTop(cell.x(), cell.z()) ? Shape.FULL_CELL : Shape.EMPTY, 1);
            }
            if (rock != null && rock.contains(cell)) { return new Cell(Shape.FULL_CELL, 1); }
            boolean ground = floor && cell.y() == -1 && cell.z() == 0 && Math.abs(cell.x()) <= 4;
            return new Cell(cell.equals(WALL) || ground ? Shape.FULL_CELL : Shape.EMPTY, 1);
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
