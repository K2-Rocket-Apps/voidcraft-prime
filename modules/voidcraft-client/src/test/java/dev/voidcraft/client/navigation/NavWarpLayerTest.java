package dev.voidcraft.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The master plan's section 8, last row, and B10's PLAN layer: the warp layer of the star map, drawn on top of any
 * level from what the ship's own warp scanner read. Each mark says what it is, how old it is and which sensor saw it,
 * and is drawn on its lane when it has one. Nothing here is worked out on the client but the words.
 */
class NavWarpLayerTest {

    private static NavMapView.MapWarpTrace trace(NavMapView.WarpTraceKind kind, int age, ComponentGrade sensor,
            Optional<Warp.Kind> drive, int lane) {
        return new NavMapView.MapWarpTrace(new NavMapView.MapPoint(10, -20), kind, age, sensor, drive, lane);
    }

    @Test
    void eachMarkSaysWhatItIsHowOldAndWhichSensorSawIt() {
        List<NavWarpLayer.Mark> marks = NavWarpLayer.of(List.of(
                trace(NavMapView.WarpTraceKind.FIELD, 0, ComponentGrade.CAPITAL, Optional.of(Warp.Kind.NORMAL), 3),
                trace(NavMapView.WarpTraceKind.DEPARTED, 3 * 1200 + 400, ComponentGrade.SUPERCAPITAL,
                        Optional.of(Warp.Kind.TRANSWARP), -1),
                trace(NavMapView.WarpTraceKind.ARRIVED, 45 * 20, ComponentGrade.STRATEGIC,
                        Optional.of(Warp.Kind.RIPTIDE), -1),
                trace(NavMapView.WarpTraceKind.FIELD, 0, ComponentGrade.LIGHT, Optional.empty(), -1)));
        assertEquals(4, marks.size());
        assertEquals("Warp field \u00b7 read now \u00b7 capital warp scanner", marks.get(0).line());
        assertTrue(marks.get(0).onLane());
        assertEquals(3, marks.get(0).lane());
        assertEquals("Departed wake \u00b7 3 min old \u00b7 supercapital warp scanner", marks.get(1).line());
        assertEquals("Transwarp", marks.get(1).drive());
        assertEquals("Arrival wake \u00b7 45 s old \u00b7 strategic warp scanner", marks.get(2).line());
        assertEquals("", marks.get(3).drive(), "a light scanner does not read her drive");
        assertEquals(-20, marks.get(3).at().z());
    }

    @Test
    void youngerMarksAreBrighterAndNoneFadesToNothing() {
        double now = NavWarpLayer.freshness(0);
        double minute = NavWarpLayer.freshness(1_200);
        double oldest = NavWarpLayer.freshness(30 * 60 * 20);
        assertEquals(1.0, now, 1e-9);
        assertTrue(minute < now && oldest < minute);
        assertTrue(oldest >= NavWarpLayer.FAINTEST, "the oldest a scanner keeps is still drawn");
    }

    @Test
    void aViewWithNoneHasAnEmptyLayer() {
        assertTrue(NavWarpLayer.of(List.of()).isEmpty());
    }
}
