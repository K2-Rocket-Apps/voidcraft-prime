package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Golden cases for which shield region a transporter beam crosses ({@link TransportPath}, ADR-0156 D1), on the
 * production field geometry: a ship turned 0, 90, 180 and 270 degrees about her vertical and about a tilted axis,
 * at the origin and near both corners of the world, entering, leaving and passing through her field.
 */
class TransportPathTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final ShieldFieldGeometry FIELD = ShieldFieldGeometry.standard();
    private static final double FAR = 200.0;

    private static ShipFrame frame(WorldPoint at, Rotation rotation) {
        return new ShipFrame(SPACE, ModelPoint.ORIGIN, at, rotation, 1.0);
    }

    private static WorldPoint offset(WorldPoint at, double dx, double dy, double dz) {
        return new WorldPoint(at.x() + dx, at.y() + dy, at.z() + dz);
    }

    /**
     * World east (+X) of a ship turned by {@code degrees} about +Y meets her: at 0 her port side (+X model), at 90 her
     * bow (model +Z turns onto world +X), at 180 her starboard side, at 270 her stern.
     */
    static Stream<Arguments> yawGolden() {
        Stream.Builder<Arguments> cases = Stream.builder();
        WorldPoint[] places = {WorldPoint.ORIGIN, new WorldPoint(29_999_000.5, 64, -29_999_000.5),
            new WorldPoint(-29_999_000.5, -300, 29_999_000.5)};
        Object[][] table = {{0, ShieldRegion.PORT}, {90, ShieldRegion.FORWARD}, {180, ShieldRegion.STARBOARD},
            {270, ShieldRegion.AFT}};
        for (WorldPoint place : places) {
            for (Object[] row : table) {
                cases.add(Arguments.of(place, row[0], row[1]));
            }
        }
        return cases.build();
    }

    @ParameterizedTest(name = "at {0}, turned {1} degrees, world east enters through {2}")
    @MethodSource("yawGolden")
    @DisplayName("a beam from world east enters the face the ship's yaw puts there")
    void entryByYaw(WorldPoint at, int degrees, ShieldRegion expected) {
        ShipFrame ship = frame(at, Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(degrees)));
        assertEquals(Optional.of(expected),
                TransportPath.entry(FIELD, ship, offset(at, FAR, 0, 0), offset(at, 0.5, 0.25, 0.5)).orElseThrow());
    }

    @ParameterizedTest(name = "at {0}, turned {1} degrees, a beam to world east leaves through {2}")
    @MethodSource("yawGolden")
    @DisplayName("a beam from a pad aboard to world east leaves through the same face")
    void exitByYaw(WorldPoint at, int degrees, ShieldRegion expected) {
        ShipFrame ship = frame(at, Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(degrees)));
        assertEquals(Optional.of(expected),
                TransportPath.exit(FIELD, ship, offset(at, 0.5, 0.25, 0.5), offset(at, FAR, 0, 0)).orElseThrow());
    }

    @Test
    @DisplayName("straight up and straight down enter dorsal and ventral whatever the yaw")
    void verticalFacesIgnoreYaw() {
        for (int degrees : new int[] {0, 90, 180, 270}) {
            ShipFrame ship = frame(WorldPoint.ORIGIN, Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(degrees)));
            assertEquals(Optional.of(ShieldRegion.DORSAL), TransportPath.entry(FIELD, ship,
                    new WorldPoint(0, FAR, 0), WorldPoint.ORIGIN).orElseThrow());
            assertEquals(Optional.of(ShieldRegion.VENTRAL), TransportPath.entry(FIELD, ship,
                    new WorldPoint(0, -FAR, 0), WorldPoint.ORIGIN).orElseThrow());
        }
    }

    @Test
    @DisplayName("rolled 90 degrees about her bow axis, world up meets her port side")
    void rollMovesDorsalToASide() {
        // A right-handed roll about +Z by +90 turns model +X (port) onto world +Y.
        ShipFrame rolled = frame(WorldPoint.ORIGIN, Rotation.ofAxisAngle(0, 0, 1, Math.PI / 2));
        assertEquals(Optional.of(ShieldRegion.PORT),
                TransportPath.entry(FIELD, rolled, new WorldPoint(0, FAR, 0), WorldPoint.ORIGIN).orElseThrow());
    }

    @Test
    @DisplayName("a beam passing straight through a third ship's field is caught where it enters her bubble")
    void passThroughCatchesAnInterveningShip() {
        ShipFrame ship = frame(WorldPoint.ORIGIN, Rotation.IDENTITY);
        assertEquals(Optional.of(ShieldRegion.STARBOARD), TransportPath.passThrough(FIELD, ship,
                new WorldPoint(-500, 0, 0), new WorldPoint(500, 0, 0)).orElseThrow());
        assertEquals(Optional.of(ShieldRegion.FORWARD), TransportPath.passThrough(FIELD, ship,
                new WorldPoint(0, 0, 500), new WorldPoint(0, 0, -500)).orElseThrow());
        assertEquals(Optional.empty(), TransportPath.passThrough(FIELD, ship,
                new WorldPoint(-500, 100, 0), new WorldPoint(500, 100, 0)).orElseThrow(), "passes above her");
        assertEquals(Optional.empty(), TransportPath.passThrough(FIELD, ship,
                new WorldPoint(-500, 0, 0), WorldPoint.ORIGIN).orElseThrow(), "ends inside: that is an entry");
    }

    @Test
    @DisplayName("a source in the band between a long hull's box and her bubble is inside her shield")
    void aSourceInTheBandIsInsideTheBubble() {
        // A capital field: the bubble reaches well past the box's bow face (ADR-0064 Amendment 3).
        ShieldFieldGeometry capital = new ShieldFieldGeometry(ModelPoint.ORIGIN,
                new dev.voidcraft.model.space.ModelVector(133, 78, 261.5), 1.0e-9, 8.0,
                dev.voidcraft.model.shield.ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                dev.voidcraft.model.shield.ShieldOutsidePolicy.CLASSIFY, ShieldRegion.DEFAULT_TIE_ORDER);
        ShipFrame ship = frame(WorldPoint.ORIGIN, Rotation.IDENTITY);
        WorldPoint band = new WorldPoint(0, 0, 261.5 + 70);
        WorldPoint pad = new WorldPoint(0, 0, 250);
        WorldPoint far = new WorldPoint(0, 0, 2_000);

        assertEquals(Optional.empty(), TransportPath.entry(capital, ship, band, pad).orElseThrow(),
                "beaming from the band to her pad crosses nothing: both ends are inside her shield");
        assertEquals(Optional.of(ShieldRegion.FORWARD), TransportPath.exit(capital, ship, band, far).orElseThrow(),
                "beaming out from the band leaves through her bubble's forward face");
        assertEquals(Optional.of(ShieldRegion.FORWARD), TransportPath.entry(capital, ship, far, band).orElseThrow(),
                "and beaming in to the band enters through it");
    }

    @Test
    @DisplayName("a transport within one ship crosses none of her faces")
    void sameShipCrossesNothing() {
        ShipFrame ship = frame(WorldPoint.ORIGIN, Rotation.ofAxisAngle(1, 1, 0, 0.7));
        WorldPoint a = ship.toWorld(new ModelPoint(4.5, 2, 6.5));
        WorldPoint b = ship.toWorld(new ModelPoint(-3.5, 2, -10.5));
        assertFalse(TransportPath.entry(FIELD, ship, a, b).orElseThrow().isPresent());
        assertFalse(TransportPath.exit(FIELD, ship, a, b).orElseThrow().isPresent());
        assertFalse(TransportPath.passThrough(FIELD, ship, a, b).orElseThrow().isPresent());
    }

    @Test
    @DisplayName("a non-unit-scale frame cannot be classified, and says so")
    void nonUnitScaleIsUnavailable() {
        ShipFrame scaled = new ShipFrame(SPACE, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 2.0);
        assertFalse(TransportPath.entry(FIELD, scaled, new WorldPoint(FAR, 0, 0), WorldPoint.ORIGIN).isAvailable());
        assertTrue(TransportPath.entry(FIELD, frame(WorldPoint.ORIGIN, Rotation.IDENTITY),
                new WorldPoint(FAR, 0, 0), WorldPoint.ORIGIN).isAvailable());
    }
}
