package dev.voidcraft.domain.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.targeting.HullArea;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan 3.2 and 3.4: where a chosen aim lies on a hull, from the box and the seat's own knowledge only. */
class AimPointsTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final double EPS = 1e-9;

    private static HullBox box(Rotation rotation) {
        ShipFrame axes = new ShipFrame(SPACE, new ModelPoint(0, 0, 0), new WorldPoint(0, 0, 0), rotation, 1.0);
        return new HullBox(new WorldPoint(0, 100, 0), new ModelVector(100, 20, 40), axes);
    }

    private static void near(WorldPoint expected, WorldPoint actual) {
        assertEquals(expected.x(), actual.x(), 1e-6, "x of " + actual);
        assertEquals(expected.y(), actual.y(), 1e-6, "y of " + actual);
        assertEquals(expected.z(), actual.z(), 1e-6, "z of " + actual);
    }

    @Test
    @DisplayName("an area is aimed at the middle of its face that the gun sees most squarely")
    void anAreaIsAimedAtTheFaceSheSees() {
        HullBox hull = box(Rotation.IDENTITY);
        // From her side: the midships third, upper half, on the side facing the gun.
        near(new WorldPoint(0, 110, -40), AimPoints.area(hull, HullArea.MIDSHIPS_UPPER, new WorldPoint(0, 100, -500)));
        // From above: the same area's top face.
        near(new WorldPoint(0, 120, 0), AimPoints.area(hull, HullArea.MIDSHIPS_UPPER, new WorldPoint(0, 600, 0)));
        // From below, an upper area has no face toward the gun: it is aimed at the side most nearly toward it.
        near(new WorldPoint(0, 110, 40),
                AimPoints.area(hull, HullArea.MIDSHIPS_UPPER, new WorldPoint(0, -400, 30)));
    }

    @Test
    @DisplayName("an end third is aimed at its end when the gun is off that end")
    void anEndThirdHasItsEndFace() {
        HullBox hull = box(Rotation.IDENTITY);
        near(new WorldPoint(-100, 90, 0), AimPoints.area(hull, HullArea.BOW_LOWER, new WorldPoint(-900, 95, 0)));
        near(new WorldPoint(100, 110, 0), AimPoints.area(hull, HullArea.STERN_UPPER, new WorldPoint(900, 105, 0)));
        // A side face of an end third is the middle of that third, not of the whole side.
        near(new WorldPoint(-200.0 / 3.0, 90, -40),
                AimPoints.area(hull, HullArea.BOW_LOWER, new WorldPoint(-60, 95, -800)));
    }

    @Test
    @DisplayName("an area turns with her: it is in her own axes, not the world's")
    void anAreaTurnsWithHer() {
        HullBox hull = box(Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2));
        // Turned a quarter about up, her length lies along the world's z and her bow third at +z.
        WorldPoint end = AimPoints.area(hull, HullArea.BOW_LOWER, new WorldPoint(0, 95, 900));
        near(new WorldPoint(0, 90, 100), end);
    }

    @Test
    @DisplayName("a cell is carried through her axes and moved by the seat's own error")
    void aCellIsCarriedWhereTheSeatBelievesHer() {
        ShipFrame frame = new ShipFrame(SPACE, new ModelPoint(10, 0, 10), new WorldPoint(500, 64, 500),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI), 1.0);
        WorldPoint at = AimPoints.cell(frame, new WorldVector(3, 0, -2), new BlockCell(12, 5, 10));
        // Two and a half model metres along +x from her anchor, turned half round, then moved by the error.
        near(new WorldPoint(500 - 2.5 + 3, 64 + 5.5, 500 - 0.5 - 2), at);
    }

    @Test
    @DisplayName("of a system's entries the nearest to the gun is chosen, the first on a tie")
    void theNearestEntryIsChosen() {
        List<WorldPoint> entries = List.of(new WorldPoint(0, 0, 50), new WorldPoint(0, 0, 10),
                new WorldPoint(0, 0, -10));
        assertEquals(1, AimPoints.nearest(entries, new WorldPoint(0, 0, 0)));
        assertEquals(0, AimPoints.nearest(entries, new WorldPoint(0, 0, 100)));
        assertEquals(-1, AimPoints.nearest(List.of(), new WorldPoint(0, 0, 0)));
    }
}
