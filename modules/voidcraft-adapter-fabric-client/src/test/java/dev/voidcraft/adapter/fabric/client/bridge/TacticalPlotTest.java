package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TacticalPlotTest {
    @Test
    void fleetUsesAMinimumRadiusAndRealRangeIntervals() {
        assertEquals(350, TacticalPlot.fleetRange(308, 382));
        assertEquals(928, TacticalPlot.fleetRange(1600, 1200), 1e-8);
        assertEquals(250, TacticalPlot.step(900));
        assertEquals(500, TacticalPlot.step(901));
        assertEquals(500, TacticalPlot.step(2200));
        assertEquals(1000, TacticalPlot.step(2201));
        assertEquals(.15, TacticalPlot.fleetSize(4, 350));
        assertEquals(.28, TacticalPlot.fleetSize(100, 1000), 1e-8);
        assertEquals(.30, TacticalPlot.fleetSize(100, 350));
    }

    @Test
    void fleetProjectsWorldShotsAndContactCentresWithTheSameOrigin() {
        var chart = new TacticalPlot(true, 500, 80, -750, 350, 0);
        var p = chart.at(675, 150, -1100);
        assertEquals(.46, p.x(), 1e-8);
        assertEquals(-.34, p.y(), 1e-8);
        assertEquals(-.92, p.z(), 1e-8);
        assertEquals(-.55, chart.at(500, -400, -750).y(), 1e-8);
        assertEquals(-.26, chart.at(500, 400, -750).y(), 1e-8);
    }

    @Test
    void mapKeepsLogarithmicDistanceAndTheEntranceAnimation() {
        var chart = new TacticalPlot(false, 50, 80, -750, 0, .5);
        var p = chart.at(50, 80, 550);
        assertEquals(0, p.x(), 1e-8);
        assertEquals(-.28, p.y(), 1e-8);
        assertEquals(.46, p.z(), 1e-8);
        assertEquals(0, chart.at(50, 80, -750).z(), 1e-8);
    }

    @Test
    void ordersUseTheSameEighteenSegmentRunningLightAcrossTheWrap() {
        assertEquals(.35, TacticalPlot.orderLight(0, 0), 1e-8);
        assertEquals(.35 + .65 * .25, TacticalPlot.orderLight(9, 0), 1e-8);
        assertEquals(.35 + .65 * .25, TacticalPlot.orderLight(0, 1.25), 1e-8);
    }
}
