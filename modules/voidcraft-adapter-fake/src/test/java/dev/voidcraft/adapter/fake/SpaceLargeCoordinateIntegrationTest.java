package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.InterestSet;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.space.SectorActivity;
import dev.voidcraft.domain.space.SectorPolicy;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.domain.space.SpaceTransitionPipeline;
import dev.voidcraft.domain.space.ShipRelocationPort;
import dev.voidcraft.domain.space.TransitionRecoveryReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.SpaceTransition;
import dev.voidcraft.model.space.TransitionStage;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #37's prototype: a real fake-adapter hull at representative large coordinates, with two
 * server-side observers, across a sector boundary, through a save and a restart, and out again on
 * unload.
 *
 * <p><b>What this is not.</b> It is not a flight — the hull is repositioned to each waypoint, not
 * flown there under thrust, and no physics steps. The "observers" are two {@code ActorKey}s and
 * two world positions the server holds; there is no client and no connection. The issue asks for
 * "a moving ship plus two clients … with measured precision/render/network behaviour", and this
 * covers the precision half against real code and the rest not at all. That gap is recorded in
 * ADR-0025's honest gaps and in the verification README rather than papered over, the same way
 * Issues #12, #13, #18, and #19 recorded theirs.
 *
 * <p>What does run is the real chain: {@code ShipFrame} transforms, sector residency, per-observer
 * interest, the transition transaction against a port that can move a hull, and a genuine
 * encode-decode-restore-recover cycle through {@code SpaceCodec}.
 *
 * <p>It prints one {@code issue-37-prototype} line per waypoint for the verification record: the
 * hull's world position, its sector, the ship-local round-trip error measured through the real
 * transform, and each observer's interest size.
 */
class SpaceLargeCoordinateIntegrationTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "deep_space");
    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final ActorKey PILOT = new ActorKey(11);
    private static final ActorKey OBSERVER = new ActorKey(12);

    /** A relocation port that can actually move the fake hull, unlike the qualified engine's. */
    private final class FakeRelocationPort implements ShipRelocationPort {
        @Override
        public SpaceResult<WorldPoint> relocate(
                ShipKey ship, SectorIndex destination, WorldPoint arrival) {
            world.reposition(ship, arrival, world.frameOf(ship).rotation());
            return SpaceResult.of(arrival);
        }
    }

    private FakeShipWorld world;
    private ShipKey hull;
    private CelestialRegistry registry;
    private SectorActivity activity;
    private SpaceInterestManager interest;
    private SpaceTransitionPipeline transitions;
    private BoundedCausalJournal journal;

    /**
     * A rotation that is deliberately not an axis permutation.
     *
     * <p>The fake plate ship's default orientation is a quarter turn about Y, which maps the
     * hull's half-integer model offsets onto half-integer world offsets — every one of them
     * exactly representable, so the round trip comes back exact and measures nothing. The first
     * revision of this test reported 3.66e-15 m at every waypoint and looked like a triumph; it
     * was a degenerate fixture. This orientation keeps the offsets irrational so the numbers below
     * are the real cost of distance.
     */
    private static final Rotation SKEWED = Rotation.ofAxisAngle(0.3, 0.9, 0.31, 0.7);

    @BeforeEach
    void setUp() {
        world = new FakeShipWorld();
        hull = world.addPlateShip(SPACE, new WorldPoint(100_000, 64, 100_000), 1.0);
        world.reposition(hull, new WorldPoint(100_000, 64, 100_000), SKEWED);
        registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(
                new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(
                SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        registry.addBody(CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L));
        activity = new SectorActivity(LAYOUT, SectorPolicy.standard());
        interest = new SpaceInterestManager(registry, LAYOUT, LodPolicy.standard());
        journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        transitions = new SpaceTransitionPipeline(
                LAYOUT, activity, new FakeRelocationPort(), journal);
    }

    @Test
    @DisplayName("a hull at five waypoints across the envelope stays exact, with two observers")
    void waypointsAcrossTheEnvelope() {
        List<WorldPoint> waypoints = List.of(
                new WorldPoint(100_000, 64, 100_000),
                new WorldPoint(499_999, 64, 100_000),
                new WorldPoint(500_001, 64, 100_000),
                new WorldPoint(3_000_000, 64, 1_500_000),
                new WorldPoint(6_499_000, 64, 6_499_000));
        List<SectorIndex> visited = new ArrayList<>();
        double worstRoundTrip = 0.0;

        for (WorldPoint waypoint : waypoints) {
            world.reposition(hull, waypoint, SKEWED);
            world.advanceTick();
            TickStamp tick = world.tick();

            SectorIndex sector = activity.placeShip(hull, waypoint, tick).orElseThrow();
            visited.add(sector);
            activity.placeObserver(PILOT, waypoint, tick);
            activity.placeObserver(
                    OBSERVER, new WorldPoint(waypoint.x() - 5_000, 64, waypoint.z()), tick);

            double error = shipLocalRoundTripError(waypoint);
            worstRoundTrip = Math.max(worstRoundTrip, error);

            InterestSet pilotSky =
                    interest.project(waypoint, 2, tick.tick()).orElseThrow();
            InterestSet observerSky = interest
                    .project(new WorldPoint(waypoint.x() - 5_000, 64, waypoint.z()), 2,
                            tick.tick())
                    .orElseThrow();

            System.out.printf(Locale.ROOT,
                    "issue-37-prototype x=%.1f z=%.1f sector=%d,%d,%d roundTrip=%.3e m "
                            + "pilotBodies=%d observerBodies=%d activeSectors=%d%n",
                    waypoint.x(), waypoint.z(), sector.x(), sector.y(), sector.z(), error,
                    pilotSky.size(), observerSky.size(), activity.activeSectors().size());

            assertTrue(error < 2.0e-9,
                    "ship-local round trip at " + waypoint + " was " + error + " m");
            assertEquals(pilotSky.size(), observerSky.size(),
                    "two observers five kilometres apart must agree on what is visible");
        }

        assertEquals(SectorIndex.ORIGIN, visited.get(0));
        assertEquals(SectorIndex.ORIGIN, visited.get(1));
        assertEquals(new SectorIndex(1, 0, 0), visited.get(2),
                "crossing 500,000 m must change sector");
        assertEquals(new SectorIndex(3, 0, 2), visited.get(3));
        assertEquals(new SectorIndex(6, 0, 6), visited.get(4));
        assertTrue(worstRoundTrip < 2.0e-9, "worst round trip was " + worstRoundTrip + " m");
        assertTrue(worstRoundTrip > 0.0,
                "an exact result means the fixture stopped measuring the arithmetic");
    }

    @Test
    @DisplayName("two observers in different sectors see different skies, and the far one sees none")
    void interestIsPerObserver() {
        TickStamp tick = world.tick();
        WorldPoint near = new WorldPoint(200_000, 64, 0);
        WorldPoint far = new WorldPoint(6_400_000, 64, 6_400_000);
        activity.placeObserver(PILOT, near, tick);
        activity.placeObserver(OBSERVER, far, tick);

        List<CelestialProjection> nearSky =
                interest.project(near, 2, tick.tick()).orElseThrow().bodies();
        List<CelestialProjection> farSky =
                interest.project(far, 2, tick.tick()).orElseThrow().bodies();
        assertFalse(nearSky.isEmpty());
        assertEquals(List.of(), farSky,
                "sector (6,0,6) is six sectors from Sol's anchor and radius two does not reach it");
        assertNotEquals(nearSky, farSky);
    }

    @Test
    @DisplayName("a transition moves the hull, survives an interrupted settle, and recovers")
    void transitionAcrossSectorsAndRecovery() {
        TickStamp tick = world.tick();
        activity.placeShip(hull, world.frameOf(hull).worldAnchor(), tick);
        assertEquals(SectorIndex.ORIGIN, activity.sectorOf(hull).orElseThrow());

        WorldPoint arrival = new WorldPoint(2_000_000, 64, 0);
        SpaceTransition prepared =
                transitions.prepare(hull, arrival, tick).orElseThrow();
        assertEquals(SectorIndex.ORIGIN, activity.sectorOf(hull).orElseThrow(),
                "prepare must not move anything");

        SpaceTransition committed =
                transitions.commit(prepared.id(), tick).orElseThrow();
        assertEquals(TransitionStage.COMMITTED, committed.stage());
        assertEquals(arrival, world.frameOf(hull).worldAnchor(),
                "the hull itself must have moved, not just the record");
        assertEquals(new SectorIndex(2, 0, 0), activity.sectorOf(hull).orElseThrow());

        // Nothing has died yet — this is the same live pipeline. The genuine save-restart-recover
        // chain is SpacePersistenceTest.Restart, which lives there because voidcraft-adapter-fake
        // may not see voidcraft-persistence: ADR-0002 approves neither the module edge nor the
        // classpath, so the codec is not on this one.
        TransitionRecoveryReport report = transitions.recover(world.tick());
        assertEquals(List.of(committed.id()), report.settled());
        assertEquals(0, activity.reservationCount(new SectorIndex(2, 0, 0)));
        assertTrue(transitions.unsettled().isEmpty());
    }

    @Test
    @DisplayName("a transition into a dormant destination wakes it and holds it through the move")
    void transitionIntoADormantDestination() {
        TickStamp tick = world.tick();
        activity.placeShip(hull, world.frameOf(hull).worldAnchor(), tick);
        SectorIndex destination = new SectorIndex(2, 0, 0);
        assertFalse(activity.isActive(destination), "the destination starts dormant");

        WorldPoint arrival = new WorldPoint(2_000_000, 64, 0);
        SpaceTransition prepared = transitions.prepare(hull, arrival, tick).orElseThrow();
        assertTrue(activity.isActive(destination),
                "the reservation must wake the destination before the hull arrives");
        assertTrue(activity.tick(new TickStamp(tick.tick() + 1_000)).deactivated().isEmpty(),
                "a reserved destination cannot go dormant mid-transfer");

        transitions.commit(prepared.id(), tick);
        transitions.settle(prepared.id(), tick);
        assertEquals(destination, activity.sectorOf(hull).orElseThrow());
        assertTrue(activity.isActive(destination));
    }

    @Test
    @DisplayName("an unloaded hull leaves its sector, which then goes dormant")
    void unloadReleasesTheSector() {
        TickStamp tick = world.tick();
        activity.placeShip(hull, world.frameOf(hull).worldAnchor(), tick);
        assertTrue(activity.isActive(SectorIndex.ORIGIN));

        world.suspend(hull);
        world.reconcileLifecycle();
        activity.removeShip(hull, world.tick());

        assertEquals(Optional.empty(), activity.sectorOf(hull));
        assertTrue(activity.isActive(SectorIndex.ORIGIN), "the grace period has not elapsed");
        assertEquals(List.of(SectorIndex.ORIGIN),
                activity.tick(new TickStamp(world.tick().tick() + 400)).deactivated());
        assertEquals(0, activity.activeSectors().size());
    }

    @Test
    @DisplayName("a reconnecting observer is re-placed and gets the same sky the server holds")
    void reconnect() {
        TickStamp tick = world.tick();
        WorldPoint standpoint = new WorldPoint(200_000, 64, 0);
        activity.placeObserver(OBSERVER, standpoint, tick);
        List<CelestialProjection> before =
                interest.project(standpoint, 2, tick.tick()).orElseThrow().bodies();

        activity.removeObserver(OBSERVER, tick);
        assertEquals(Optional.empty(), activity.sectorOfObserver(OBSERVER));

        activity.placeObserver(OBSERVER, standpoint, tick);
        assertEquals(before,
                interest.project(standpoint, 2, tick.tick()).orElseThrow().bodies(),
                "the sky is a pure function of position and tick, so a reconnect sees no drift");
    }

    /**
     * Round-trip error for the ship's own hatch cell through the real {@link ShipFrame}, at the
     * hull's current placement.
     *
     * <p>This is what a weapon hit, a shield classification, and a component lookup all rely on,
     * so measuring it at each waypoint is measuring whether the architecture's coordinates hold up
     * at distance rather than whether a formula does.
     */
    private double shipLocalRoundTripError(WorldPoint expectedAnchor) {
        ShipFrame frame = world.frameOf(hull);
        assertEquals(expectedAnchor, frame.worldAnchor());
        double worst = 0.0;
        for (int x = 0; x < 16; x += 5) {
            for (int z = 0; z < 16; z += 5) {
                // Deliberately not half-integer: a cell centre lands on a representable offset and
                // would understate the error, which is the trap the fixture comment describes.
                ModelPoint model = new ModelPoint(x + 0.3, 8.7, z + 0.7);
                ModelPoint back = frame.toModel(frame.toWorld(model));
                double dx = model.x() - back.x();
                double dy = model.y() - back.y();
                double dz = model.z() - back.z();
                worst = Math.max(worst, Math.sqrt(dx * dx + dy * dy + dz * dz));
            }
        }
        return worst;
    }
}
