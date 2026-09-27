package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Golden face, edge, corner, grazing, interior, outside, and invalid classification cases.
 *
 * <p>Every asserted region is hand-derived from the documented axes and tie order. A test that
 * only round-tripped {@code toModel(toWorld(p))} would pass a classifier that picked the wrong
 * face on a rotated ship.
 */
class ShieldClassificationGoldenTest {

    private static final double SHIP_SCALE_TOLERANCE = 1.0e-9;
    private static final double WORLD_LIMIT_TOLERANCE = 1.0e-6;
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ShieldFieldGeometry UNIT = ShieldFieldGeometry.unitBox();
    private static final ShipFrame IDENTITY = new ShipFrame(
            OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);

    private static ShieldClassification classify(
            ShipFrame frame, ModelPoint local, WorldVector incoming, WorldVector normal) {
        WorldPoint impact = frame.toWorld(local);
        Optional<WorldVector> in = incoming.length() == 0.0
                ? Optional.empty()
                : Optional.of(frame.toWorld(new ModelVector(incoming.x(), incoming.y(), incoming.z())));
        Optional<WorldVector> n = normal.length() == 0.0
                ? Optional.empty()
                : Optional.of(frame.toWorld(new ModelVector(normal.x(), normal.y(), normal.z())));
        return ShieldClassifier.classify(UNIT, frame, impact, in, n).orElseThrow();
    }

    private static ShieldClassification classifyLocal(double x, double y, double z) {
        return classify(IDENTITY, new ModelPoint(x, y, z), WorldVector.ZERO, WorldVector.ZERO);
    }

    @Nested
    @DisplayName("canonical axes")
    class Axes {

        @ParameterizedTest(name = "{0} at ({1},{2},{3})")
        @CsvSource({
            "FORWARD,0,0,1",
            "AFT,0,0,-1",
            "PORT,1,0,0",
            "STARBOARD,-1,0,0",
            "DORSAL,0,1,0",
            "VENTRAL,0,-1,0"
        })
        void faceCentres(ShieldRegion region, double x, double y, double z) {
            ShieldClassification hit = classifyLocal(x, y, z);
            assertEquals(region, hit.region());
            assertEquals(ShieldOccupancy.SURFACE, hit.occupancy());
            assertEquals(x, hit.localImpact().x(), SHIP_SCALE_TOLERANCE);
            assertEquals(y, hit.localImpact().y(), SHIP_SCALE_TOLERANCE);
            assertEquals(z, hit.localImpact().z(), SHIP_SCALE_TOLERANCE);
        }
    }

    @Nested
    @DisplayName("ties")
    class Ties {

        @Test
        @DisplayName("a forward-port edge is FORWARD because +Z precedes +X in the tie order")
        void forwardPortEdge() {
            assertEquals(ShieldRegion.FORWARD, classifyLocal(1, 0, 1).region());
        }

        @Test
        @DisplayName("a port-aft edge is PORT because +X precedes -Z")
        void portAftEdge() {
            assertEquals(ShieldRegion.PORT, classifyLocal(1, 0, -1).region());
        }

        @Test
        @DisplayName("a starboard-aft edge is AFT because -Z precedes -X")
        void starboardAftEdge() {
            assertEquals(ShieldRegion.AFT, classifyLocal(-1, 0, -1).region());
        }

        @Test
        @DisplayName("a three-axis corner at +X+Y+Z is FORWARD")
        void positiveCorner() {
            assertEquals(ShieldRegion.FORWARD, classifyLocal(1, 1, 1).region());
        }

        @Test
        @DisplayName("the exact origin (all axes tied at zero) is FORWARD")
        void originDefaultsToForward() {
            ShieldClassification hit = classifyLocal(0, 0, 0);
            assertEquals(ShieldRegion.FORWARD, hit.region());
            assertEquals(ShieldOccupancy.INTERIOR, hit.occupancy());
        }
    }

    @Nested
    @DisplayName("interior, exterior, grazing, invalid")
    class OccupancyCases {

        @Test
        @DisplayName("an interior point without incoming uses the offset, so +X is PORT")
        void interiorOffset() {
            ShieldClassification hit = classifyLocal(0.2, 0, 0);
            assertEquals(ShieldRegion.PORT, hit.region());
            assertEquals(ShieldOccupancy.INTERIOR, hit.occupancy());
        }

        @Test
        @DisplayName("an interior point with incoming classifies by -incoming")
        void interiorIncoming() {
            ShieldClassification hit = classify(
                    IDENTITY,
                    new ModelPoint(0.1, 0.1, 0.1),
                    new WorldVector(-1, 0, 0),
                    WorldVector.ZERO);
            assertEquals(ShieldRegion.PORT, hit.region());
            assertEquals(ShieldOccupancy.INTERIOR, hit.occupancy());
        }

        @Test
        @DisplayName("a near-field miss still names the side it sits on")
        void exteriorOffset() {
            ShieldClassification hit = classifyLocal(3, 0, 0);
            assertEquals(ShieldRegion.PORT, hit.region());
            assertEquals(ShieldOccupancy.EXTERIOR, hit.occupancy());
        }

        @Test
        @DisplayName("a far-field miss beyond eight half-extents is INVALID_IMPACT")
        void farFieldRefused() {
            ShieldResult<ShieldClassification> result = ShieldClassifier.classify(
                    UNIT,
                    IDENTITY,
                    new WorldPoint(20, 0, 0),
                    Optional.empty(),
                    Optional.empty());
            assertEquals(ShieldFaultCode.INVALID_IMPACT, result.fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a grazing surface hit keeps the face the point sits on, not the incoming axis")
        void grazingKeepsFace() {
            ShieldClassification hit = classify(
                    IDENTITY,
                    new ModelPoint(1, 0.3, 0.4),
                    new WorldVector(0, 0, 1),
                    WorldVector.ZERO);
            assertEquals(ShieldRegion.PORT, hit.region());
            assertEquals(ShieldOccupancy.SURFACE, hit.occupancy());
        }

        @Test
        @DisplayName("a surface normal overrides offset when present")
        void surfaceNormalWins() {
            ShieldClassification hit = classify(
                    IDENTITY,
                    new ModelPoint(1, 0, 0),
                    WorldVector.ZERO,
                    new WorldVector(0, 0, 1));
            assertEquals(ShieldRegion.FORWARD, hit.region());
        }

        @Test
        @DisplayName("a zero incoming vector is treated as absent, not as a degenerate axis")
        void zeroIncomingIsAbsent() {
            ShieldClassification hit = classify(
                    IDENTITY,
                    new ModelPoint(1, 0, 0),
                    WorldVector.ZERO,
                    WorldVector.ZERO);
            assertEquals(ShieldRegion.PORT, hit.region());
            assertTrue(hit.localIncoming().isEmpty());
        }

        @Test
        @DisplayName("REFUSE interior policy rejects the origin")
        void refuseInterior() {
            ShieldFieldGeometry refuse = new ShieldFieldGeometry(
                    ModelPoint.ORIGIN,
                    new ModelVector(1, 1, 1),
                    1.0e-9,
                    8.0,
                    ShieldInteriorPolicy.REFUSE,
                    ShieldOutsidePolicy.CLASSIFY,
                    ShieldRegion.DEFAULT_TIE_ORDER);
            ShieldResult<ShieldClassification> result = ShieldClassifier.classify(
                    refuse, IDENTITY, WorldPoint.ORIGIN, Optional.empty(), Optional.empty());
            assertEquals(ShieldFaultCode.INVALID_IMPACT, result.fault().orElseThrow().code());
        }

        @Test
        @DisplayName("metre epsilon is per-axis, so a 1.5e-6 m gap on the long face is EXTERIOR")
        void nonCubicEpsilonIsMetres() {
            ShieldFieldGeometry standard = ShieldFieldGeometry.standard();
            ShieldResult<ShieldClassification> exterior = ShieldClassifier.classify(
                    standard,
                    IDENTITY,
                    new WorldPoint(16.0 + 1.5e-6, 0, 0),
                    Optional.empty(),
                    Optional.empty());
            assertEquals(ShieldOccupancy.EXTERIOR, exterior.orElseThrow().occupancy());
            ShieldResult<ShieldClassification> surface = ShieldClassifier.classify(
                    standard,
                    IDENTITY,
                    new WorldPoint(16.0 + 0.5e-6, 0, 0),
                    Optional.empty(),
                    Optional.empty());
            assertEquals(ShieldOccupancy.SURFACE, surface.orElseThrow().occupancy());
        }

        @Test
        @DisplayName("a non-unit scale is refused rather than classified")
        void scaledFrameRefused() {
            ShipFrame scaled = new ShipFrame(
                    OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 2.0);
            ShieldResult<ShieldClassification> result = ShieldClassifier.classify(
                    UNIT, scaled, new WorldPoint(0, 0, 2), Optional.empty(), Optional.empty());
            assertEquals(ShieldFaultCode.INVALID_IMPACT, result.fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("translated, rotated, moving, large-coordinate")
    class Frames {

        @Test
        @DisplayName("a translated identity still classifies by model offset, not world axes")
        void translated() {
            ShipFrame frame = new ShipFrame(
                    OVERWORLD,
                    ModelPoint.ORIGIN,
                    new WorldPoint(100, 64, -200),
                    Rotation.IDENTITY,
                    1.0);
            WorldPoint impact = frame.toWorld(new ModelPoint(0, 0, 1));
            ShieldClassification hit = ShieldClassifier.classify(
                    UNIT, frame, impact, Optional.empty(), Optional.empty()).orElseThrow();
            assertEquals(ShieldRegion.FORWARD, hit.region());
            assertEquals(1.0, hit.localImpact().z(), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("a quarter-turn about +Y maps model +Z (FORWARD) onto world +X")
        void rotated() {
            Rotation yaw = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);
            ShipFrame frame = new ShipFrame(
                    OVERWORLD, ModelPoint.ORIGIN, new WorldPoint(10, 70, 20), yaw, 1.0);
            WorldPoint impact = frame.toWorld(new ModelPoint(0, 0, 1));
            assertEquals(11.0, impact.x(), SHIP_SCALE_TOLERANCE);
            assertEquals(70.0, impact.y(), SHIP_SCALE_TOLERANCE);
            assertEquals(20.0, impact.z(), SHIP_SCALE_TOLERANCE);
            ShieldClassification hit = ShieldClassifier.classify(
                    UNIT, frame, impact, Optional.empty(), Optional.empty()).orElseThrow();
            assertEquals(ShieldRegion.FORWARD, hit.region());
        }

        @Test
        @DisplayName("the same world point on a moved ship is a different region")
        void movingShip() {
            WorldPoint worldHit = new WorldPoint(0, 0, 1);
            ShieldClassification before = ShieldClassifier.classify(
                    UNIT, IDENTITY, worldHit, Optional.empty(), Optional.empty()).orElseThrow();
            assertEquals(ShieldRegion.FORWARD, before.region());
            ShipFrame moved = new ShipFrame(
                    OVERWORLD,
                    ModelPoint.ORIGIN,
                    new WorldPoint(0, 0, 2),
                    Rotation.IDENTITY,
                    1.0);
            ShieldClassification after = ShieldClassifier.classify(
                    UNIT, moved, worldHit, Optional.empty(), Optional.empty()).orElseThrow();
            assertEquals(ShieldRegion.AFT, after.region());
        }

        @Test
        @DisplayName("classification at the world limit still recovers the model face")
        void largeCoordinates() {
            double limit = 30_000_000.0;
            ModelPoint fieldOrigin = new ModelPoint(2.0e5, 64, 2.0e5);
            ShieldFieldGeometry geometry = new ShieldFieldGeometry(
                    fieldOrigin,
                    new ModelVector(1, 1, 1),
                    1.0e-9,
                    8.0,
                    ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                    ShieldOutsidePolicy.CLASSIFY,
                    ShieldRegion.DEFAULT_TIE_ORDER);
            ShipFrame frame = new ShipFrame(
                    OVERWORLD,
                    fieldOrigin,
                    new WorldPoint(limit, 64, limit),
                    Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2),
                    1.0);
            ModelPoint local = new ModelPoint(2.0e5, 64, 2.0e5 + 1);
            WorldPoint impact = frame.toWorld(local);
            ShieldClassification hit = ShieldClassifier.classify(
                    geometry, frame, impact, Optional.empty(), Optional.empty()).orElseThrow();
            assertEquals(ShieldRegion.FORWARD, hit.region());
            assertEquals(local.x(), hit.localImpact().x(), WORLD_LIMIT_TOLERANCE);
            assertEquals(local.y(), hit.localImpact().y(), WORLD_LIMIT_TOLERANCE);
            assertEquals(local.z(), hit.localImpact().z(), WORLD_LIMIT_TOLERANCE);
        }
    }

    @Nested
    @DisplayName("debug visualisation")
    class Debug {

        @Test
        @DisplayName("each debug face centre classifies as that face")
        void debugMatchesClassification() {
            ShipFrame frame = new ShipFrame(
                    OVERWORLD,
                    ModelPoint.ORIGIN,
                    new WorldPoint(50, 80, -30),
                    Rotation.ofAxisAngle(0, 1, 0, Math.PI / 4),
                    1.0);
            for (ShieldDebugFace face : ShieldClassifier.debugFaces(UNIT, frame)) {
                ShieldClassification hit = ShieldClassifier.classify(
                        UNIT, frame, face.worldCentre(), Optional.empty(), Optional.empty())
                        .orElseThrow();
                assertEquals(face.region(), hit.region(), face.region().name());
                assertEquals(face.worldOutward(), frame.toWorld(face.region().outwardAxis()));
            }
        }
    }
}

class ShieldValueTest {

    @Test
    @DisplayName("region ordinals are append-only for the persistence schema")
    void regionOrdinalsAreStable() {
        assertEquals(0, ShieldRegion.FORWARD.ordinal());
        assertEquals(1, ShieldRegion.AFT.ordinal());
        assertEquals(2, ShieldRegion.PORT.ordinal());
        assertEquals(3, ShieldRegion.STARBOARD.ordinal());
        assertEquals(4, ShieldRegion.DORSAL.ordinal());
        assertEquals(5, ShieldRegion.VENTRAL.ordinal());
        assertEquals(6, ShieldRegion.values().length);
    }

    @Test
    @DisplayName("fault codes declare a class and the set is closed")
    void faultCodesAreClosed() {
        assertEquals(11, ShieldFaultCode.values().length);
        assertSame(FaultClass.TRANSIENT, ShieldFaultCode.FRAME_VERSION_MISMATCH.faultClass());
        assertSame(FaultClass.DEGRADED, ShieldFaultCode.UNAUTHORIZED_ORIGIN.faultClass());
        assertSame(FaultClass.DEGRADED, ShieldFaultCode.OVERCHARGE_LIMIT.faultClass());
        assertSame(FaultClass.TRANSIENT, ShieldFaultCode.QUADRANT_UNAVAILABLE.faultClass());
        assertSame(FaultClass.DEGRADED, ShieldFaultCode.FREQUENCY_LIMIT.faultClass());
    }
}
