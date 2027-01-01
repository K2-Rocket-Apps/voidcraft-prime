package dev.voidcraft.domain.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

class PlanetTransformsTest {
    static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    static final double R = 145_000;
    static final double EPS = 1.0e-6;
    static final PlanetBinding BINDING = new PlanetBinding(EARTH, 1, OVERWORLD, R, 5_800, 0, 0);
    static final ModelPoint ANCHOR = new ModelPoint(20_000_003.25, 64.5, -19_000_002.5);

    static BodyFrame body(long tick, WorldPoint centre, Rotation rotation) {
        return new BodyFrame(EARTH, SPACE, tick, centre, rotation, WorldVector.ZERO, WorldVector.ZERO);
    }

    static Motion motion(WorldPoint position, WorldVector velocity, Rotation rotation) {
        return new Motion(new ShipFrame(SPACE, ANCHOR, position, rotation, 1), velocity, WorldVector.ZERO);
    }

    static BodyFrame still() {
        return body(0, WorldPoint.ORIGIN, Rotation.IDENTITY);
    }

    /** The fallback arrival of a crossing, for a hull that gained a block after it was recorded. */
    @Test
    void aRecordedArrivalIsAnchoredAtHerCentreOfMassAsItIsNow() {
        Rotation turned = Rotation.ofAxisAngle(0, 0, 1, Math.PI / 2);
        Motion recorded = motion(new WorldPoint(10, 400, -30), new WorldVector(0, -20, 5), turned);
        ModelPoint heavier = new ModelPoint(ANCHOR.x() + 0.25, ANCHOR.y() + 0.5, ANCHOR.z());

        Motion arrival = PlanetTransforms.anchoredAt(recorded, heavier);

        assertEquals(heavier, arrival.frame().modelAnchor());
        ModelPoint bow = new ModelPoint(ANCHOR.x() + 9, ANCHOR.y() - 2, ANCHOR.z() + 4);
        assertEquals(0, arrival.frame().toWorld(bow).minus(recorded.frame().toWorld(bow)).length(), EPS,
                "every block of hers arrives where it was going to");
        assertEquals(turned, arrival.frame().rotation());
        assertEquals(recorded.linearVelocity(), arrival.linearVelocity());
        assertEquals(recorded.angularVelocity(), arrival.angularVelocity());
        assertEquals(recorded, PlanetTransforms.anchoredAt(recorded, ANCHOR), "an unchanged hull arrives as recorded");
    }

    @Test
    void everyFaceHasItsOwnCentreAndProperUnscaledBasis() {
        // Independent table in texture order: columns are chart +X, +Y (normal), +Z in body axes.
        int[][][] bases = {
            {{0, 0, 1}, {1, 0, 0}, {0, 1, 0}}, {{0, 0, 1}, {-1, 0, 0}, {0, -1, 0}},
            {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, {{1, 0, 0}, {0, -1, 0}, {0, 0, -1}},
            {{1, 0, 0}, {0, 0, 1}, {0, -1, 0}}, {{1, 0, 0}, {0, 0, -1}, {0, 1, 0}}
        };
        for (CubeFace face : CubeFace.values()) {
            int[][] basis = bases[face.ordinal()];
            assertVector(vector(basis[0]), face.u());
            assertVector(vector(basis[1]), face.normal());
            assertVector(vector(basis[2]), face.v());
            assertEquals(1, face.u().cross(face.normal()).dot(face.v()), EPS);
            WorldVector normal = vector(basis[1]);
            SurfaceMotion mapped = PlanetTransforms.toSurface(BINDING, still(), motion(
                    WorldPoint.ORIGIN.plus(normal.scaled(R + 200)), WorldVector.ZERO, Rotation.IDENTITY));
            assertEquals(face, mapped.address().face());
            assertEquals(0, mapped.address().u(), EPS);
            assertEquals(0, mapped.address().v(), EPS);
            assertEquals(200, mapped.height(), EPS);
            ShipFrame surface = PlanetTransforms.surfaceFrame(BINDING, mapped);
            assertEquals(BINDING.chartCentre(face).plus(new WorldVector(0, 200, 0)), surface.worldAnchor());
            assertEquals(ANCHOR, surface.modelAnchor());
            assertEquals(1, surface.scale());
            assertEquals(7, surface.toWorld(ANCHOR.plus(new ModelVector(7, 0, 0)))
                    .distanceTo(surface.worldAnchor()), EPS, "the hull is never projected or scaled");
            assertVector(new WorldVector(0, 1, 0), mapped.rotation().rotate(
                    new ModelVector(normal.x(), normal.y(), normal.z())));
            assertVector(new WorldVector(1, 0, 0), mapped.rotation().rotate(
                    new ModelVector(basis[0][0], basis[0][1], basis[0][2])));
            assertVector(new WorldVector(0, 0, 1), mapped.rotation().rotate(
                    new ModelVector(basis[2][0], basis[2][1], basis[2][2])));
        }
    }

    @Test
    void allTwelveEdgesAndEightCornersUseXThenYThenZAndClosedFaceEndpoints() {
        int checked = 0;
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (Math.abs(x) + Math.abs(y) + Math.abs(z) < 2) {
                        continue;
                    }
                    CubeFace expected = x != 0 ? (x > 0 ? CubeFace.POS_X : CubeFace.NEG_X)
                            : (y > 0 ? CubeFace.POS_Y : CubeFace.NEG_Y);
                    Motion input = motion(new WorldPoint(x * R, y * R, z * R), WorldVector.ZERO, Rotation.IDENTITY);
                    SurfaceMotion mapped = PlanetTransforms.toSurface(BINDING, still(), input);
                    assertEquals(expected, mapped.address().face());
                    assertTrue(Math.abs(mapped.address().u()) <= R && Math.abs(mapped.address().v()) <= R);
                    assertMotion(input, PlanetTransforms.toSpace(BINDING, still(), mapped));
                    checked++;
                }
            }
        }
        assertEquals(20, checked);
        for (CubeFace face : CubeFace.values()) {
            WorldPoint centre = BINDING.chartCentre(face);
            for (int u : new int[] {-1, 1}) {
                for (int v : new int[] {-1, 1}) {
                    PlanetAddress address = BINDING.addressAt(OVERWORLD,
                            centre.plus(new WorldVector(u * R, 10, v * R))).orElseThrow();
                    assertEquals(face, address.face());
                    assertEquals(u * R, address.u());
                    assertEquals(v * R, address.v());
                }
            }
        }
    }

    @Test
    void atlasPreservesSpawnUsesSixtyFourBlockGuttersAndNeverChangesWorldBorder() {
        PlanetBinding binding = PlanetBinding.atSpawn(EARTH, 1, OVERWORLD, R, 5_800, -1, -17);
        assertEquals(-16, binding.homeX());
        assertEquals(-32, binding.homeZ());
        assertEquals(new WorldPoint(-16, 64, -32), binding.chartCentre(CubeFace.POS_Y));
        assertEquals(new WorldPoint(-580_144, 64, -32), binding.chartCentre(CubeFace.POS_X));
        WorldPoint eastEdge = binding.chartCentre(CubeFace.POS_X).plus(new WorldVector(R, 0, 0));
        WorldPoint westEdge = binding.chartCentre(CubeFace.NEG_X).plus(new WorldVector(-R, 0, 0));
        assertEquals(64, westEdge.x() - eastEdge.x());
        assertTrue(binding.addressAt(OVERWORLD, eastEdge.plus(new WorldVector(32, 0, 0))).isEmpty());
        assertTrue(binding.addressAt(SPACE, binding.chartCentre(CubeFace.POS_Y)).isEmpty());
        binding.requireWithinBorder(-1_000_000, -1_000_000, 1_000_000, 1_000_000);
        assertThrows(IllegalArgumentException.class, () -> binding.requireWithinBorder(-500_000, -500_000,
                500_000, 500_000));
        assertThrows(IllegalArgumentException.class, () -> binding.requireWithinBorder(0, 0, Double.NaN, 1));
    }

    @Test
    void inverseUsesReturnTickAndIsAccurateNearWorldLimitWithNonzeroShipAnchor() {
        Rotation tilt = Rotation.ofAxisAngle(1, 2, 3, 0.71);
        BodyFrame departure = new BodyFrame(EARTH, SPACE, 42, new WorldPoint(29_799_000, 2_000, 29_799_000),
                tilt, new WorldVector(7_800, -20, 41), new WorldVector(0.001, 0.002, -0.003));
        for (CubeFace face : CubeFace.values()) {
            WorldVector local = face.normal().scaled(R + 2_000).plus(face.u().scaled(70_000))
                    .plus(face.v().scaled(-20_000));
            WorldVector offset = tilt.rotate(new ModelVector(local.x(), local.y(), local.z()));
            Motion input = new Motion(new ShipFrame(SPACE, ANCHOR, departure.centre().plus(offset),
                    Rotation.ofAxisAngle(-1, 3, 2, 1.4), 1), new WorldVector(10, -4, 17),
                    new WorldVector(0.2, -0.3, 0.4));
            SurfaceMotion mapped = PlanetTransforms.toSurface(BINDING, departure, input);
            assertMotion(input, PlanetTransforms.toSpace(BINDING, departure, mapped));
            WorldPoint returnCentre = departure.centre().plus(new WorldVector(700, 20, 50));
            BodyFrame returned = new BodyFrame(EARTH, SPACE, 1_000, returnCentre,
                    Rotation.ofAxisAngle(0, 1, 0, 1.2), departure.linearVelocity(), departure.angularVelocity());
            Motion later = PlanetTransforms.toSpace(BINDING, returned, mapped);
            assertTrue(later.frame().worldAnchor().distanceTo(input.frame().worldAnchor()) > 1_000);
            SurfaceMotion again = PlanetTransforms.toSurface(BINDING, returned, later);
            assertEquals(mapped.address().u(), again.address().u(), EPS);
            assertEquals(mapped.address().v(), again.address().v(), EPS);
            assertVector(mapped.linearVelocity(), again.linearVelocity());
            assertRotation(mapped.rotation(), again.rotation());
        }
    }

    @Test
    void projectionDerivativeIncludesTangentialMotionCausedByChangingHeight() {
        // +Y: b=(R/2, 2R, R/4). u=R/4, v=R/8. Pure outward motion decreases both chart coordinates.
        Motion outward = motion(new WorldPoint(R / 2, 2 * R, R / 4), new WorldVector(0, 8, 0), Rotation.IDENTITY);
        SurfaceMotion mapped = PlanetTransforms.toSurface(BINDING, still(), outward);
        assertVector(new WorldVector(-1, 8, -0.5), mapped.linearVelocity());
        Motion tangential = motion(outward.frame().worldAnchor(), new WorldVector(12, 0, 6), Rotation.IDENTITY);
        SurfaceMotion tangent = PlanetTransforms.toSurface(BINDING, still(), tangential);
        assertVector(new WorldVector(6, 0, 3), tangent.linearVelocity());
        assertMotion(outward, PlanetTransforms.toSpace(BINDING, still(), mapped));
    }

    @Test
    void stationaryRelativeHullHasNoVelocityAfterSubtractingOrbitAndSpin() {
        WorldPoint point = new WorldPoint(4_000, R + 1_000, -2_000);
        WorldVector omega = new WorldVector(0, 0.002, 0);
        WorldVector orbit = new WorldVector(7_800, 0, 0);
        BodyFrame body = new BodyFrame(EARTH, SPACE, 4, WorldPoint.ORIGIN, Rotation.IDENTITY, orbit, omega);
        Motion input = new Motion(new ShipFrame(SPACE, ANCHOR, point, Rotation.IDENTITY, 1),
                orbit.plus(omega.cross(point.minus(WorldPoint.ORIGIN))), omega);
        SurfaceMotion surface = PlanetTransforms.toSurface(BINDING, body, input);
        assertVector(WorldVector.ZERO, surface.linearVelocity());
        assertVector(WorldVector.ZERO, surface.angularVelocity());
        assertMotion(input, PlanetTransforms.toSpace(BINDING, body, surface));
    }

    @Test
    void assistanceIsExplicitPreservesPilotSpeedAndCannotBeMistakenForADerivative() {
        BodyFrame body = new BodyFrame(EARTH, SPACE, 0, WorldPoint.ORIGIN, Rotation.ofAxisAngle(0, 0, 1, 0.4),
                new WorldVector(7_800, 0, 0), new WorldVector(0, 0.002, 0));
        Motion pilot = motion(new WorldPoint(4_000, R + 10_000, -2_000), new WorldVector(3, -4, 12),
                Rotation.ofAxisAngle(1, 1, 0, 0.3));
        SurfaceMotion captured = PlanetTransforms.captureAssisted(BINDING, body, pilot, false);
        assertEquals(13, captured.linearVelocity().length(), EPS);
        assertMotion(pilot, PlanetTransforms.releaseAssisted(BINDING, body, captured));
        assertThrows(IllegalArgumentException.class,
                () -> PlanetTransforms.captureAssisted(BINDING, body, pilot, true));
        assertThrows(IllegalArgumentException.class, () -> PlanetTransforms.toSpace(BINDING, body, captured));
        SurfaceMotion derivative = PlanetTransforms.toSurface(BINDING, body, pilot);
        assertThrows(IllegalArgumentException.class, () -> PlanetTransforms.releaseAssisted(BINDING, body, derivative));
    }

    @Test
    void assistedCarryIsAppliedOnceToTheCurrentWorldPoseAndNeverAccumulated() {
        BodyFrame body = new BodyFrame(EARTH, SPACE, 0, WorldPoint.ORIGIN, Rotation.IDENTITY,
                new WorldVector(7_800, 0, 0), new WorldVector(0, 0.002, 0));
        Motion pilot = motion(new WorldPoint(5_000, R + 1_000, 0), new WorldVector(3, -4, 12), Rotation.IDENTITY);
        SurfaceMotion relative = PlanetTransforms.captureAssisted(BINDING, body, pilot, false);
        Motion carried = PlanetTransforms.carryAssisted(BINDING, body, relative);
        assertVector(new WorldVector(7_803, -4, 2), carried.linearVelocity());
        assertVector(body.angularVelocity(), carried.angularVelocity());
        assertMotion(carried, PlanetTransforms.carryAssisted(BINDING, body, relative));
        assertMotion(pilot, PlanetTransforms.releaseAssisted(BINDING, body, relative));
    }

    @Test
    void exactWorldLimitPointAndInvertedQuaternionRoundTrip() {
        WorldPoint point = new WorldPoint(29_999_000.125, 64.25, -29_999_000.75);
        BodyFrame body = body(0, point.plus(new WorldVector(-R - 700, -17, 22)), Rotation.IDENTITY);
        Motion input = motion(point, new WorldVector(-15, 3, 7), new Rotation(0, 0, 0, -1));
        assertMotion(input, PlanetTransforms.toSpace(BINDING, body, PlanetTransforms.toSurface(BINDING, body, input)));
    }

    @Test
    void aBodyDrawnSmallerInSpaceMapsOntoItsFullSurface() {
        // ADR-0176 D5a option 1: Luna is drawn 1,000 m in space and generated 39,542 m on her surface.
        var luna = dev.voidcraft.model.planet.PlanetProfiles.LUNA;
        PlanetBinding binding = new PlanetBinding(luna.body(), 1, luna.surface(), luna.radiusBlocks(), 0, 0, 0);
        double scale = PlanetTransforms.spaceScale(binding);
        assertEquals(1_000.0 / luna.radiusBlocks(), scale, 1e-12);
        assertEquals(1.0, PlanetTransforms.spaceScale(BINDING), 0, "Earth is drawn at its surface size");
        BodyFrame frame = new BodyFrame(luna.body(), SPACE, 0, WorldPoint.ORIGIN, Rotation.IDENTITY,
                WorldVector.ZERO, WorldVector.ZERO);
        // 50 m above the drawn +Y face in space is 50 / scale above the surface face.
        WorldPoint above = new WorldPoint(100, 1_050, -200);
        WorldVector b = PlanetTransforms.bodyPoint(binding, frame, above);
        assertEquals(1_050 / scale, b.y(), 1e-6);
        assertEquals(50 / scale, PlanetApproach.faceHeight(binding, b), 1e-6);
        // ADR-0181: her distance to the capture line is measured as drawn in space, at the surface's scale.
        assertEquals(0, PlanetIntercept.boundaryDistance(binding, frame, above), 1e-6);
        WorldPoint farAbove = new WorldPoint(0, 1_000 + 5_000, 0);
        assertEquals(5_000 - PlanetApproach.captureHeight(binding) * scale,
                PlanetIntercept.boundaryDistance(binding, frame, farAbove), 1e-6);
        Motion input = motion(above, new WorldVector(4, -2, 1), Rotation.IDENTITY);
        var surface = PlanetTransforms.toSurface(binding, frame, input);
        assertEquals(50 / scale, surface.height(), 1e-6);
        assertMotion(input, PlanetTransforms.toSpace(binding, frame, surface));
        // A pilot keeps her own speed through the assisted capture; only positions are rescaled.
        var pilot = PlanetTransforms.captureAssisted(binding, frame, input, false);
        assertMotion(input, PlanetTransforms.releaseAssisted(binding, frame, pilot));
    }

    @Test
    void analyticOrbitDerivativeKeepsSubMetreMotionAndAddsParentVelocity() {
        OrbitElements orbit = OrbitElements.flat(EARTH, 1, 24_000, 0);
        WorldVector parent = new WorldVector(10, 20, 30);
        WorldVector velocity = PlanetTransforms.orbitVelocity(orbit, 0, 100_000, parent);
        assertEquals(10, velocity.x(), 1e-12);
        assertEquals(20, velocity.y(), 1e-12);
        assertEquals(30 + 2 * Math.PI * 20 / 24_000 / 100_000, velocity.z(), 1e-12);
        OrbitElements inclined = new OrbitElements(EARTH, 100_000, 24_000, 6_000, 500, 700);
        WorldVector atQuarter = PlanetTransforms.orbitVelocity(inclined, 0, 1, WorldVector.ZERO);
        double speed = 100_000 * 2 * Math.PI * 20 / 24_000;
        assertVector(new WorldVector(-speed * Math.cos(0.7), 0, speed * Math.sin(0.7)), atQuarter);
        assertVector(atQuarter, PlanetTransforms.orbitVelocity(inclined, -24_000, 1, WorldVector.ZERO));
    }

    @Test
    void spinUsesTheSkyTiltThenLocalYSpinAndTheSameTickClock() {
        BodyLook look = new BodyLook(0, 2_400, 600, 409, SurfaceCategory.BARREN, 0, 0, 0, 0, 0, 0, 0);
        BodyFrame frame = PlanetTransforms.spinningFrame(EARTH, SPACE, 600, WorldPoint.ORIGIN,
                WorldVector.ZERO, look);
        assertVector(new WorldVector(-1, 0, 0), frame.rotation().rotate(new ModelVector(1, 0, 0)));
        assertVector(new WorldVector(0, Math.cos(0.409), Math.sin(0.409)),
                frame.rotation().rotate(new ModelVector(0, 1, 0)));
        assertVector(new WorldVector(0, Math.cos(0.409), Math.sin(0.409)).scaled(2 * Math.PI * 20 / 2_400),
                frame.angularVelocity());
        assertRotation(frame.rotation(), PlanetTransforms.spinningFrame(EARTH, SPACE, 600 + 2_400_000_000L,
                WorldPoint.ORIGIN, WorldVector.ZERO, look).rotation());
    }

    @Test
    void invalidInputsAndWrongBindingsAreRefusedBeforeAnyWorldWork() {
        assertThrows(IllegalArgumentException.class, () -> new PlanetBinding(EARTH, 1, OVERWORLD, Double.NaN, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PlanetBinding(EARTH, 1, OVERWORLD, R, -1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PlanetBinding(EARTH, 0, OVERWORLD, R, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PlanetBinding(EARTH, 1, OVERWORLD, R, 0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new PlanetAddress(EARTH, 1, CubeFace.POS_X, Double.NaN, 0));
        assertThrows(IllegalArgumentException.class, () -> PlanetTransforms.toSurface(BINDING, still(),
                motion(WorldPoint.ORIGIN, WorldVector.ZERO, Rotation.IDENTITY)));
        Motion scaled = new Motion(new ShipFrame(SPACE, ANCHOR, new WorldPoint(0, R, 0), Rotation.IDENTITY, 2),
                WorldVector.ZERO, WorldVector.ZERO);
        assertThrows(IllegalArgumentException.class, () -> PlanetTransforms.toSurface(BINDING, still(), scaled));
        Motion wrongWorld = new Motion(new ShipFrame(OVERWORLD, ANCHOR, new WorldPoint(0, R, 0), Rotation.IDENTITY, 1),
                WorldVector.ZERO, WorldVector.ZERO);
        assertThrows(IllegalArgumentException.class, () -> PlanetTransforms.toSurface(BINDING, still(), wrongWorld));
        SurfaceMotion surface = PlanetTransforms.toSurface(BINDING, still(),
                motion(new WorldPoint(0, R, 0), WorldVector.ZERO, Rotation.IDENTITY));
        PlanetBinding changed = new PlanetBinding(EARTH, 2, OVERWORLD, R, 5_800, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> PlanetTransforms.toSpace(changed, still(), surface));
        CelestialKey luna = new CelestialKey("voidcraft", "sol/luna");
        PlanetBinding moon = new PlanetBinding(luna, 1, new DimensionKey("voidcraft", "luna"), 10_000, 0, 0, 0);
        assertFalse(moon.surface().equals(BINDING.surface()));
        assertThrows(IllegalArgumentException.class, () -> PlanetTransforms.toSpace(moon, still(), surface));
    }

    private static WorldVector vector(int[] values) {
        return new WorldVector(values[0], values[1], values[2]);
    }

    static void assertVector(WorldVector expected, WorldVector actual) {
        assertEquals(expected.x(), actual.x(), EPS);
        assertEquals(expected.y(), actual.y(), EPS);
        assertEquals(expected.z(), actual.z(), EPS);
    }

    static void assertRotation(Rotation expected, Rotation actual) {
        double dot = expected.x() * actual.x() + expected.y() * actual.y()
                + expected.z() * actual.z() + expected.w() * actual.w();
        assertEquals(1, Math.abs(dot), 1e-10, "quaternions are equivalent up to sign");
    }

    static void assertMotion(Motion expected, Motion actual) {
        assertEquals(expected.frame().dimension(), actual.frame().dimension());
        assertEquals(expected.frame().modelAnchor(), actual.frame().modelAnchor());
        assertEquals(0, expected.frame().worldAnchor().distanceTo(actual.frame().worldAnchor()), EPS);
        assertRotation(expected.frame().rotation(), actual.frame().rotation());
        assertVector(expected.linearVelocity(), actual.linearVelocity());
        assertVector(expected.angularVelocity(), actual.angularVelocity());
    }
}
