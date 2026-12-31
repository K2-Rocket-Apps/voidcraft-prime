package dev.voidcraft.model.hull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EngineViewTest {

    private static final DimensionKey WORLD = new DimensionKey("voidcraft", "space");
    private static final RegionId HERE = RegionId.local(WORLD);
    private static final ShipId FIRST = new ShipId(0, 1);
    private static final ShipId LAST = new ShipId(-1, 0);
    private static final int O = ShipBand.ORIGIN_XZ;
    private static final CellBox END = new CellBox(O, 1280, O, O, 1280, O);
    private static final CellBox HULL = new CellBox(O, 1280, O, O + 8, 1280, O);
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(1, 0, 0, 0, 1, 0, 0, 0, 1);

    private static HullPose pose(double x) {
        return new HullPose(HERE, x, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0);
    }

    private static HullState state(ShipId ship, long number, long group, List<HullPose> poses) {
        HullView view = new HullView(ship, number, 1, 10, 4, END, Map.of());
        return new HullState(WORLD, view, poses, 3, group, 1000, ShipBand.PIVOT, INERTIA, Activity.AWAKE, 0, HULL);
    }

    @Test
    void aRotatedBowIsInRangeEvenWhenOnlyTheSternChanged() {
        var poses = new ArrayList<>(List.of(pose(32), pose(16), pose(0)));
        var one = state(FIRST, 19, 2, poses);
        var two = state(LAST, 3, 2, poses);
        poses.clear();
        var hulls = new HashMap<>(Map.of(LAST, two, FIRST, one));
        var view = new EngineView(HERE, 44, 125, 51, hulls);
        hulls.clear();
        assertEquals(3, one.poses().size());
        var bow = new WorldPoint(-9, -0.5, 0.5);
        assertEquals(List.of(one, two), view.near(WorldAabb.around(WORLD, bow, 0)));
        var other = new DimensionKey("minecraft", "overworld");
        assertTrue(view.near(WorldAabb.around(other, bow, 100)).isEmpty());
        assertTrue(view.near(WorldAabb.around(WORLD, new WorldPoint(-9.1, 0, 0), 0)).isEmpty());
        assertEquals(List.of(one, two), view.groupOf(LAST));
        assertThrows(UnsupportedOperationException.class, () -> view.hulls().clear());
        assertThrows(UnsupportedOperationException.class, () -> one.poses().clear());
        assertThrows(UnsupportedOperationException.class, () -> view.groupOf(FIRST).clear());
    }

    @Test
    void twoUnlinkedShipsDoNotFormAGroupAndANewSessionCannotRebindAnId() {
        var poses = List.of(pose(0), pose(0), pose(0));
        var one = state(FIRST, 19, 0, poses);
        var two = state(LAST, 21, 0, poses);
        var view = new EngineView(HERE, 3, 9, 1, Map.of(FIRST, one, LAST, two));
        assertEquals(List.of(one), view.groupOf(FIRST));
        assertTrue(view.groupOf(new ShipId(0, 2)).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new EngineView(HERE, 3, 9, 1, Map.of(FIRST, two)));
        assertThrows(IllegalArgumentException.class, () ->
                new EngineView(HERE, 3, 9, 1, Map.of(FIRST, one, LAST, state(LAST, 19, 0, poses))));
        assertThrows(IllegalArgumentException.class, () -> state(FIRST, 19, 0, List.of(pose(0))));
    }
}
