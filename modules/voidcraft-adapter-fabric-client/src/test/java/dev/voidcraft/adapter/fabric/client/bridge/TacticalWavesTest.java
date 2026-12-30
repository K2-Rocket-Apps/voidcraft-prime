package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import org.junit.jupiter.api.Test;

class TacticalWavesTest {
    @Test
    void theTableOnlyPulsesForNewSurveyCoverageOnTheSameTarget() {
        var scan = new BridgeTable.SurveyPulse();
        scan.observe(1, 12, 500);
        assertEquals(-1, scan.phase(500));
        scan.observe(1, 18, 800);
        assertEquals(0, scan.phase(800));
        scan.observe(1, 17, 950);
        scan.observe(1, 18, 1200);
        assertEquals(.5, scan.phase(1350), 1e-8);
        assertEquals(-1, scan.phase(1900));
        scan.observe(1, 24, 1901);
        scan.observe(2, 30, 1950);
        assertEquals(-1, scan.phase(1960));
        scan.observe(-2, 50, 2100);
        scan.observe(-2, 55, 2200);
        assertEquals(-1, scan.phase(2210));
    }

    private static final BlockRegion HULL = BlockRegion.between(
            new BlockCell(-28000000, 120, 14000000), new BlockCell(-27999981, 129, 14000039));
    private static final ModelPoint HIT = new ModelPoint(-27999987, 125, 14000024);

    @Test
    void localHitKeepsItsBearingAndMeetsTheFittedSurface() {
        var waves = new TacticalWaves();
        waves.impact(6, HULL, HIT, 500);
        var hit = waves.visible(6, 560).get(0);
        assertEquals(.6, hit.dx(), 1e-8);
        assertEquals(0, hit.dy());
        assertEquals(.8, hit.dz(), 1e-8);
        double reach = TacticalWaves.distance(hit.dx(), hit.dy(), hit.dz(), new double[] {.5, .32, 1});
        assertEquals(1, Math.pow(.6 * reach / .5, 2) + Math.pow(.8 * reach, 2), 1e-8);
    }

    @Test
    void theSixLatestHitsExpireAtTheDemoLifetimeAndCannotFollowAnotherShip() {
        var waves = new TacticalWaves();
        for (int i = 0; i < 8; i++) {
            waves.impact(6, HULL, HIT, 500 + i);
        }
        assertEquals(6, waves.visible(6, 1000).size());
        assertEquals(502, waves.visible(6, 1000).get(0).atMs());
        assertEquals(1, waves.visible(6, 2707).size());
        assertTrue(waves.visible(6, 2708).isEmpty());
        waves.impact(6, HULL, HIT, 3000);
        assertTrue(waves.visible(7, 3001).isEmpty());
        assertTrue(waves.visible(6, 3002).isEmpty());
    }

    @Test
    void theHullCentreHasNoImpactDirection() {
        var waves = new TacticalWaves();
        waves.impact(6, HULL, new ModelPoint(-27999990, 125, 14000020), 500);
        assertTrue(waves.visible(6, 501).isEmpty());
    }
}
