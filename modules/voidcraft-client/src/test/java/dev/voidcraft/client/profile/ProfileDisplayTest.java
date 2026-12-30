package dev.voidcraft.client.profile;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ProfileDisplayTest {
    @Test
    void defaultCompactPositionAndEveryEditedScaleFitTinyAndLargeScreens() {
        var defaults = ProfileDisplay.DEFAULT;
        var settings = defaults.scale(2).alpha(40).rows(4).span(300).compact(false).anchor(3);
        assertEquals(settings, ProfileDisplay.parse(settings.save()));
        assertNotEquals(defaults, settings);
        assertEquals(defaults, ProfileDisplay.parse("v1,NaN,Infinity,100,40,9,0,0"));
        assertEquals(defaults, ProfileDisplay.parse("broken"));
        for (int width : new int[] {192, 320, 1680}) {
            for (int height : new int[] {80, 240, 1050}) {
                var box = settings.move(9000, -50, width, height).layout(width, height);
                assertEquals(width, box.x() + box.width());
                assertEquals(0, box.y());
                assertTrue(box.x() >= 0 && box.height() <= height);
                var snap = defaults.move(4, 5, width, height).layout(width, height);
                assertEquals(0, snap.x());
                assertEquals(0, snap.y());
            }
        }
        var origin = defaults.anchor(0).nudge(1, 1, 800, 500).layout(800, 500);
        assertEquals(1, origin.x());
        assertEquals(1, origin.y());
    }

    @Test
    void everyValidImportedValueCanCycleWithoutLeavingTheValidRange() {
        var config = ProfileDisplay.parse("v1,0,0,1.9,41,12,10,1");
        assertEquals(.5, config.nextScale().scale());
        assertEquals(100, config.nextAlpha().alpha());
    }

    @Test
    void graphOnlyAndShortPagesReserveExactlyTheirVisibleRows() {
        var display = ProfileDisplay.DEFAULT.compact(false).rows(8).anchor(3);
        var graph = display.layout(640, 400, 0);
        assertEquals(122, graph.height());
        assertEquals(400, graph.y() + graph.height());
        assertEquals(144, display.layout(640, 400, 2).height());
        assertEquals(210, display.layout(640, 400, 12).height());
        assertEquals(38, display.compact(true).layout(640, 400, 0).height());
        var drag = display.move(45, 275, 640, 400, 0);
        assertEquals(278, drag.layout(640, 400, 0).y());
    }
}
