package dev.voidcraft.model.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Golden coordinate examples for ADR-0006.
 *
 * <p>Every number in this file is either hand-derived or exact in binary floating point. A test
 * that only asserts {@code toModel(toWorld(p)) == p} would pass against a transform that rotates
 * the wrong way, so the rotation cases assert the actual axis mapping.
 */
class CoordinateGoldenTest {

    /** Metres. Round-trip tolerance the ADR publishes for ship-scale offsets. */
    private static final double SHIP_SCALE_TOLERANCE = 1.0e-9;

    /** Metres. Round-trip tolerance the ADR publishes at the world coordinate limit. */
    private static final double WORLD_LIMIT_TOLERANCE = 1.0e-6;

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    /** A quarter turn about +Y. Right-handed, so it maps +X to -Z. */
    private static final Rotation QUARTER_TURN_Y = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);

    private static void assertPoint(double x, double y, double z, WorldPoint actual, double tolerance) {
        assertEquals(x, actual.x(), tolerance, "x");
        assertEquals(y, actual.y(), tolerance, "y");
        assertEquals(z, actual.z(), tolerance, "z");
    }

    private static void assertPoint(double x, double y, double z, ModelPoint actual, double tolerance) {
        assertEquals(x, actual.x(), tolerance, "x");
        assertEquals(y, actual.y(), tolerance, "y");
        assertEquals(z, actual.z(), tolerance, "z");
    }

    private static void assertVector(double x, double y, double z, WorldVector actual, double tolerance) {
        assertEquals(x, actual.x(), tolerance, "x");
        assertEquals(y, actual.y(), tolerance, "y");
        assertEquals(z, actual.z(), tolerance, "z");
    }

    @Nested
    @DisplayName("rotation")
    class RotationCases {

        @Test
        @DisplayName("a quarter turn about +Y maps +X to -Z and leaves +Y alone")
        void quarterTurnAboutY() {
            assertVector(0, 0, -1, QUARTER_TURN_Y.rotate(new ModelVector(1, 0, 0)), SHIP_SCALE_TOLERANCE);
            assertVector(0, 1, 0, QUARTER_TURN_Y.rotate(new ModelVector(0, 1, 0)), SHIP_SCALE_TOLERANCE);
            assertVector(1, 0, 0, QUARTER_TURN_Y.rotate(new ModelVector(0, 0, 1)), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("unrotate undoes rotate")
        void inverseUndoes() {
            ModelVector v = new ModelVector(0.3, -4.5, 12.25);
            ModelVector back = QUARTER_TURN_Y.unrotate(QUARTER_TURN_Y.rotate(v));
            assertEquals(v.x(), back.x(), SHIP_SCALE_TOLERANCE);
            assertEquals(v.y(), back.y(), SHIP_SCALE_TOLERANCE);
            assertEquals(v.z(), back.z(), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("a non-unit quaternion is refused rather than silently normalised")
        void nonUnitRefused() {
            assertThrows(IllegalArgumentException.class, () -> new Rotation(0, 0, 0, 2));
        }

        @Test
        @DisplayName("a non-finite component is refused")
        void nonFiniteRefused() {
            assertThrows(IllegalArgumentException.class, () -> new Rotation(Double.NaN, 0, 0, 1));
        }

        @Test
        @DisplayName("normalising an almost-unit quaternion is explicit, not implicit")
        void normalisationIsExplicit() {
            Rotation r = Rotation.normalized(0, 3, 0, 0);
            assertEquals(1.0, r.y(), SHIP_SCALE_TOLERANCE);
            assertEquals(0.0, r.w(), SHIP_SCALE_TOLERANCE);
        }
    }

    @Nested
    @DisplayName("point versus vector")
    class PointVersusVector {

        private final ShipFrame translated = new ShipFrame(
                OVERWORLD,
                ModelPoint.ORIGIN,
                new WorldPoint(100, 64, -200),
                Rotation.IDENTITY,
                1.0);

        @Test
        @DisplayName("a point picks up the translation and a vector does not")
        void translationAppliesToPointsOnly() {
            assertPoint(103, 64, -200, translated.toWorld(new ModelPoint(3, 0, 0)), SHIP_SCALE_TOLERANCE);
            assertVector(3, 0, 0, translated.toWorld(new ModelVector(3, 0, 0)), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("the same three numbers reach different world coordinates as a point and as a vector")
        void sameNumbersDifferentMeaning() {
            WorldPoint asPoint = translated.toWorld(new ModelPoint(3, 0, 0));
            WorldVector asVector = translated.toWorld(new ModelVector(3, 0, 0));
            assertNotEquals(asPoint.x(), asVector.x());
        }

        @Test
        @DisplayName("uniform scale scales offsets between points but never a free vector")
        void scaleAppliesToOffsetsOnly() {
            ShipFrame doubled = new ShipFrame(
                    OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 2.0);
            assertPoint(6, 0, 0, doubled.toWorld(new ModelPoint(3, 0, 0)), SHIP_SCALE_TOLERANCE);
            assertVector(3, 0, 0, doubled.toWorld(new ModelVector(3, 0, 0)), SHIP_SCALE_TOLERANCE);
        }
    }

    /**
     * Every scale-bearing conversion, at every scale.
     *
     * <p>An earlier revision exercised scale on {@code toWorld(ModelPoint)} alone. A reviewer
     * deleted the scale factor from {@code toModel}, {@code toBody}, and {@code fromBody} and the
     * whole suite still passed, which made ADR-0006's "the scaling arithmetic is golden-tested"
     * false for three of the four. Voidcraft refuses a non-unit-scale ship at the port, so none of
     * this is reachable today — which is exactly why it needed a test rather than a reader.
     */
    @Nested
    @DisplayName("scale, on every conversion that carries it")
    class ScaleCases {

        private ShipFrame frameAt(double scale) {
            return new ShipFrame(
                    OVERWORLD,
                    new ModelPoint(8, 8, 8),
                    new WorldPoint(1000, 70, 2000),
                    QUARTER_TURN_Y,
                    scale);
        }

        @ParameterizedTest(name = "scale {0}")
        @ValueSource(doubles = {1.0, 2.0, 0.5, 8.0})
        @DisplayName("a model point round-trips through world space at any scale")
        void pointRoundTrip(double scale) {
            ShipFrame frame = frameAt(scale);
            ModelPoint start = new ModelPoint(-3.5, 12.25, 7.125);
            assertPoint(start.x(), start.y(), start.z(),
                    frame.toModel(frame.toWorld(start)), SHIP_SCALE_TOLERANCE);
        }

        @ParameterizedTest(name = "scale {0}")
        @ValueSource(doubles = {1.0, 2.0, 0.5, 8.0})
        @DisplayName("a body offset round-trips through model space at any scale")
        void bodyRoundTrip(double scale) {
            ShipFrame frame = frameAt(scale);
            ModelPoint start = new ModelPoint(-4, 19.5, 33.25);
            assertPoint(start.x(), start.y(), start.z(),
                    frame.fromBody(frame.toBody(start)), SHIP_SCALE_TOLERANCE);
        }

        @ParameterizedTest(name = "scale {0}")
        @ValueSource(doubles = {2.0, 0.5, 8.0})
        @DisplayName("toModel actually divides by the scale rather than ignoring it")
        void toModelAppliesScale(double scale) {
            ShipFrame frame = frameAt(scale);
            // Five metres of model displacement along +X becomes 5*scale world metres along -Z.
            WorldPoint world = new WorldPoint(1000, 70, 2000 - 5.0 * scale);
            assertPoint(13, 8, 8, frame.toModel(world), SHIP_SCALE_TOLERANCE);
        }

        @ParameterizedTest(name = "scale {0}")
        @ValueSource(doubles = {2.0, 0.5, 8.0})
        @DisplayName("toBody actually multiplies by the scale rather than ignoring it")
        void toBodyAppliesScale(double scale) {
            BodyOffset offset = frameAt(scale).toBody(new ModelPoint(11, 8, 8));
            assertEquals(3.0 * scale, offset.x(), SHIP_SCALE_TOLERANCE);
        }

        @ParameterizedTest(name = "scale {0}")
        @ValueSource(doubles = {2.0, 0.5, 8.0})
        @DisplayName("fromBody actually divides by the scale rather than ignoring it")
        void fromBodyAppliesScale(double scale) {
            ModelPoint point = frameAt(scale).fromBody(new BodyOffset(3.0 * scale, 0, 0));
            assertEquals(11.0, point.x(), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("only a scale of exactly one is the scale Voidcraft supports")
        void onlyUnitScaleIsSupported() {
            assertTrue(frameAt(1.0).isUnitScale());
            assertFalse(frameAt(2.0).isUnitScale());
            assertFalse(frameAt(1.0 + 1e-12).isUnitScale());
        }
    }

    @Nested
    @DisplayName("composition")
    class Composition {

        private final ShipFrame frame = new ShipFrame(
                OVERWORLD,
                new ModelPoint(8, 8, 8),
                new WorldPoint(1000, 70, 2000),
                QUARTER_TURN_Y,
                1.0);

        @Test
        @DisplayName("block to model to world to model to block returns the cell it started from")
        void fullChainRoundTrip() {
            BlockCell start = new BlockCell(3, 8, 12);
            WorldPoint world = frame.toWorld(start.centreInModel());
            BlockCell back = frame.toModel(world).containingCell();
            assertEquals(start, back);
        }

        @Test
        @DisplayName("the chain holds for every cell of a plate, not just a convenient one")
        void chainHoldsAcrossAPlate() {
            for (int x = -8; x <= 8; x++) {
                for (int z = -8; z <= 8; z++) {
                    BlockCell cell = new BlockCell(x, 8, z);
                    assertEquals(cell, frame.toModel(frame.toWorld(cell.centreInModel())).containingCell(),
                            "cell " + cell);
                }
            }
        }

        @Test
        @DisplayName("a corner is not a centre, so composing through the wrong one is visible")
        void cornerIsNotCentre() {
            BlockCell cell = new BlockCell(3, 8, 12);
            assertNotEquals(frame.toWorld(cell.centreInModel()), frame.toWorld(cell.cornerInModel()));
        }
    }

    @Nested
    @DisplayName("model to world")
    class ModelToWorld {

        /** A ship whose model anchor (10, 0, 0) sits at world (1000, 70, 2000), turned a quarter turn. */
        private final ShipFrame frame = new ShipFrame(
                OVERWORLD,
                new ModelPoint(10, 0, 0),
                new WorldPoint(1000, 70, 2000),
                QUARTER_TURN_Y,
                1.0);

        @Test
        @DisplayName("the model anchor lands exactly on the world anchor")
        void anchorIsExact() {
            assertPoint(1000, 70, 2000, frame.toWorld(new ModelPoint(10, 0, 0)), 0.0);
        }

        @Test
        @DisplayName("a point five metres along +X from the anchor lands five metres along -Z")
        void offsetRotates() {
            assertPoint(1000, 70, 1995, frame.toWorld(new ModelPoint(15, 0, 0)), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("the inverse returns the model point it started from")
        void inverseRoundTrip() {
            ModelPoint start = new ModelPoint(-3.5, 12.25, 7.125);
            assertPoint(start.x(), start.y(), start.z(),
                    frame.toModel(frame.toWorld(start)), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("a world vector converts back to the model vector it came from")
        void vectorRoundTrip() {
            ModelVector start = new ModelVector(0, -9.81, 0);
            ModelVector back = frame.toModel(frame.toWorld(start));
            assertEquals(start.y(), back.y(), SHIP_SCALE_TOLERANCE);
        }
    }

    @Nested
    @DisplayName("large coordinates")
    class LargeCoordinates {

        @Test
        @DisplayName("a round trip at the world coordinate limit stays inside the published tolerance")
        void roundTripAtWorldLimit() {
            ShipFrame frame = new ShipFrame(
                    OVERWORLD,
                    ModelPoint.ORIGIN,
                    new WorldPoint(29_999_000, 320, -29_999_000),
                    Rotation.ofAxisAngle(0, 1, 0, 0.7),
                    1.0);
            ModelPoint start = new ModelPoint(128.25, -64.5, 96.75);
            ModelPoint back = frame.toModel(frame.toWorld(start));
            assertPoint(start.x(), start.y(), start.z(), back, WORLD_LIMIT_TOLERANCE);
        }

        @Test
        @DisplayName("anchoring at the body origin keeps the error governed by the ship, not by the world")
        void anchoringBoundsTheError() {
            ModelPoint start = new ModelPoint(128.25, -64.5, 96.75);
            Rotation rotation = Rotation.ofAxisAngle(0, 1, 0, 0.7);
            ShipFrame nearOrigin = new ShipFrame(
                    OVERWORLD, ModelPoint.ORIGIN, new WorldPoint(0, 320, 0), rotation, 1.0);
            ShipFrame atLimit = new ShipFrame(
                    OVERWORLD, ModelPoint.ORIGIN, new WorldPoint(29_999_000, 320, -29_999_000), rotation, 1.0);

            double nearError = error(start, nearOrigin.toModel(nearOrigin.toWorld(start)));
            double limitError = error(start, atLimit.toModel(atLimit.toWorld(start)));

            assertTrue(limitError <= WORLD_LIMIT_TOLERANCE,
                    "error at the world limit was " + limitError);
            assertTrue(nearError <= SHIP_SCALE_TOLERANCE,
                    "error near the origin was " + nearError);
        }

        private double error(ModelPoint expected, ModelPoint actual) {
            return Math.max(Math.abs(expected.x() - actual.x()),
                    Math.max(Math.abs(expected.y() - actual.y()), Math.abs(expected.z() - actual.z())));
        }
    }

    @Nested
    @DisplayName("body space")
    class BodySpace {

        private final ShipFrame frame = new ShipFrame(
                OVERWORLD,
                new ModelPoint(8, 8, 8),
                new WorldPoint(500, 100, 500),
                QUARTER_TURN_Y,
                1.0);

        @Test
        @DisplayName("the body origin is the frame's model anchor, so it is the zero offset")
        void bodyOriginIsZero() {
            BodyOffset offset = frame.toBody(new ModelPoint(8, 8, 8));
            assertEquals(0.0, offset.x(), 0.0);
            assertEquals(0.0, offset.y(), 0.0);
            assertEquals(0.0, offset.z(), 0.0);
        }

        @Test
        @DisplayName("body offsets share the model axes, so no rotation happens between them")
        void bodySharesModelAxes() {
            BodyOffset offset = frame.toBody(new ModelPoint(11, 8, 8));
            assertEquals(3.0, offset.x(), SHIP_SCALE_TOLERANCE);
            assertEquals(0.0, offset.z(), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("a body offset converts back to the model point it came from")
        void bodyRoundTrip() {
            ModelPoint start = new ModelPoint(-4, 19.5, 33.25);
            assertPoint(start.x(), start.y(), start.z(),
                    frame.fromBody(frame.toBody(start)), SHIP_SCALE_TOLERANCE);
        }
    }

    @Nested
    @DisplayName("block space")
    class BlockSpace {

        @Test
        @DisplayName("a block's model centre is offset by half a metre on every axis")
        void blockCentre() {
            assertPoint(3.5, -4.5, 0.5, new BlockCell(3, -5, 0).centreInModel(), 0.0);
        }

        @Test
        @DisplayName("a block's model corner is the integer coordinate itself")
        void blockCorner() {
            assertPoint(3.0, -5.0, 0.0, new BlockCell(3, -5, 0).cornerInModel(), 0.0);
        }

        @Test
        @DisplayName("negative model coordinates floor rather than truncate toward zero")
        void negativeCoordinatesFloor() {
            assertEquals(new BlockCell(-1, -1, -1), new ModelPoint(-0.25, -0.75, -1.0).containingCell());
            assertEquals(new BlockCell(0, 0, 0), new ModelPoint(0.25, 0.75, 0.0).containingCell());
        }

        @Test
        @DisplayName("a block centre round-trips back to its own cell")
        void centreRoundTrip() {
            BlockCell cell = new BlockCell(-17, 42, -3);
            assertEquals(cell, cell.centreInModel().containingCell());
        }

        @Test
        @DisplayName("a block region reports the exact number of cells it covers")
        void regionVolume() {
            BlockRegion region = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(1, 2, 3));
            assertEquals(2L * 3L * 4L, region.cellCount());
            assertTrue(region.contains(new BlockCell(1, 2, 3)));
            assertTrue(!region.contains(new BlockCell(2, 2, 3)));
        }

        @Test
        @DisplayName("a region is built from the corners in either order")
        void regionNormalisesCorners() {
            assertEquals(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(1, 2, 3)),
                    BlockRegion.between(new BlockCell(1, 2, 3), new BlockCell(0, 0, 0)));
        }

        @Test
        @DisplayName("a region whose cell count would overflow a long is refused, not silently wrong")
        void regionRefusesOverflow() {
            IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                    () -> BlockRegion.between(
                            new BlockCell(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE),
                            new BlockCell(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE)));
            assertTrue(thrown.getMessage().contains("cannot be counted"));
        }

        @Test
        @DisplayName("the widest region that can be counted still reports an exact count")
        void widestCountableRegion() {
            BlockRegion region = BlockRegion.between(
                    new BlockCell(0, 0, 0), new BlockCell(2_000_000, 2_000_000, 1_000));
            assertEquals(2_000_001L * 2_000_001L * 1_001L, region.cellCount());
        }

        @Test
        @DisplayName("a model coordinate outside block index range is refused in this API's vocabulary")
        void containingCellRefusesOutOfRange() {
            assertThrows(IllegalArgumentException.class,
                    () -> new ModelPoint(3.0e9, 0, 0).containingCell());
            assertThrows(IllegalArgumentException.class,
                    () -> new ModelPoint(0, -3.0e9, 0).containingCell());
        }

        @Test
        @DisplayName("the extremes of block index range still convert")
        void containingCellAtTheExtremes() {
            assertEquals(new BlockCell(Integer.MAX_VALUE, 0, 0),
                    new ModelPoint(Integer.MAX_VALUE, 0.5, 0.5).containingCell());
            assertEquals(new BlockCell(Integer.MIN_VALUE, 0, 0),
                    new ModelPoint(Integer.MIN_VALUE, 0.5, 0.5).containingCell());
        }

        @Test
        @DisplayName("offsetting a cell past the index range is refused rather than wrapping")
        void offsetRefusesOverflow() {
            assertThrows(ArithmeticException.class,
                    () -> new BlockCell(Integer.MAX_VALUE, 0, 0).offset(1, 0, 0));
        }
    }

    @Nested
    @DisplayName("value discipline")
    class ValueDiscipline {

        @Test
        @DisplayName("a non-finite coordinate is refused at construction, not at the physics backend")
        void nonFiniteCoordinateRefused() {
            assertThrows(IllegalArgumentException.class, () -> new WorldPoint(Double.NaN, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> new ModelPoint(0, Double.POSITIVE_INFINITY, 0));
            assertThrows(IllegalArgumentException.class, () -> new ModelVector(0, 0, Double.NEGATIVE_INFINITY));
            assertThrows(IllegalArgumentException.class, () -> new WorldVector(Double.NaN, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> new BodyOffset(Double.NaN, 0, 0));
        }

        @Test
        @DisplayName("a frame with a non-positive or non-finite scale is refused")
        void badScaleRefused() {
            assertThrows(IllegalArgumentException.class, () -> new ShipFrame(
                    OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 0.0));
            assertThrows(IllegalArgumentException.class, () -> new ShipFrame(
                    OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, Double.NaN));
        }

        @Test
        @DisplayName("every coordinate space names itself, so an unlabelled vector cannot exist")
        void spacesAreNamed() {
            assertEquals(CoordinateSpace.WORLD, new WorldPoint(0, 0, 0).space());
            assertEquals(CoordinateSpace.WORLD, new WorldVector(0, 0, 0).space());
            assertEquals(CoordinateSpace.MODEL, new ModelPoint(0, 0, 0).space());
            assertEquals(CoordinateSpace.MODEL, new ModelVector(0, 0, 0).space());
            assertEquals(CoordinateSpace.BODY, new BodyOffset(0, 0, 0).space());
            assertEquals(CoordinateSpace.BLOCK, new BlockCell(0, 0, 0).space());
        }

        @Test
        @DisplayName("RENDER space is declared but has no server-side value type")
        void renderSpaceIsDeclaredOnly() {
            assertTrue(CoordinateSpace.RENDER.isClientOnly());
            assertTrue(!CoordinateSpace.WORLD.isClientOnly());
            assertTrue(!CoordinateSpace.MODEL.isClientOnly());
        }

        @Test
        @DisplayName("a dimension key rejects an empty namespace or path")
        void dimensionKeyValidated() {
            assertThrows(IllegalArgumentException.class, () -> new DimensionKey("", "overworld"));
            assertThrows(IllegalArgumentException.class, () -> new DimensionKey("minecraft", ""));
        }
    }

    @Nested
    @DisplayName("torque arithmetic")
    class TorqueArithmetic {

        @Test
        @DisplayName("the cross product gives the torque a force at an offset produces")
        void crossProduct() {
            ModelVector arm = new ModelVector(2, 0, 0);
            ModelVector force = new ModelVector(0, 3, 0);
            ModelVector torque = arm.cross(force);
            assertEquals(0.0, torque.x(), SHIP_SCALE_TOLERANCE);
            assertEquals(0.0, torque.y(), SHIP_SCALE_TOLERANCE);
            assertEquals(6.0, torque.z(), SHIP_SCALE_TOLERANCE);
        }

        @Test
        @DisplayName("a force applied through the centre of mass produces no torque")
        void noTorqueThroughCentre() {
            ModelPoint centreOfMass = new ModelPoint(8, 8, 8);
            ModelPoint application = new ModelPoint(8, 12, 8);
            ModelVector force = new ModelVector(0, -500, 0);
            ModelVector torque = application.minus(centreOfMass).cross(force);
            assertEquals(0.0, torque.length(), SHIP_SCALE_TOLERANCE);
        }
    }
}
