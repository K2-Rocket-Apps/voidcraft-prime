package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ShipLoad;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ShipyardLoadTest {

    @Test
    void sameAddressInTwoResidentShipLevelsNeverLoadsTheWorld() {
        List<ShipKey> requested = new ArrayList<>();
        ScenarioStage stage = (ScenarioStage) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {ScenarioStage.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("keepLoaded")) {
                        throw new AssertionError("accessed the host " + method);
                    }
                    requested.add((ShipKey) args[0]);
                    assertEquals(ShipBand.ORIGIN_XZ, ((ShipLoad.Box) args[1]).minX());
                    return ShipLoad.resident();
                });
        for (ShipyardLoad.Mode mode : ShipyardLoad.Mode.values()) {
            requested.clear();
            for (long number : List.of(1L, 2L)) {
                int x = ShipBand.ORIGIN_XZ;
                try (ShipLoad load = ShipyardLoad.open(stage, FakeShipWorld.OVERWORLD, new ShipKey(number), mode,
                        x, x, x + 96, x + 96)) {
                    assertTrue(load.advance());
                    assertEquals(0, load.chunks());
                }
            }
            assertEquals(List.of(new ShipKey(1), new ShipKey(2)), requested);
        }
    }

    @Test
    void theChunkBackedEngineKeepsItsStripsAndReleasesThemOnce() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        int before = stage.forcedChunks();
        ShipLoad load = ShipyardLoad.open(stage, FakeShipWorld.OVERWORLD, new ShipKey(1),
                ShipyardLoad.Mode.STREAM, -64, -32, 95, 47);
        assertFalse(load.advance());
        assertTrue(load.progressed());
        for (int tick = 0; tick < 100 && !load.advance(); tick++) {
            assertTrue(load.chunks() > 0);
        }
        assertTrue(load.advance());
        assertEquals(50, load.chunks());
        assertEquals(before + 50, stage.forcedChunks());
        load.close();
        load.close();
        assertEquals(before, stage.forcedChunks());
        assertThrows(IllegalStateException.class, load::advance);
    }

    @Test
    void aStreamedCapitalKeepsOnlyItsLoadedExtentAndGivesBackEveryStrip() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        ShipKey ship = new ShipKey(1);
        try (ShipLoad margin = ShipyardLoad.open(stage, FakeShipWorld.OVERWORLD, ship,
                ShipyardLoad.Mode.STREAM, -16, -16, 33 * 16 + 15, 18 * 16 + 15)) {
            for (int tick = 0; tick < 1000 && !margin.advance(); tick++) {
                assertTrue(margin.chunks() > 0);
            }
            assertTrue(margin.advance());
            assertEquals(700, stage.forcedChunks());
        }
        try (ShipLoad extent = ShipyardLoad.open(stage, FakeShipWorld.OVERWORLD, ship,
                ShipyardLoad.Mode.LOADED_EXTENT, 0, 0, 33 * 16 - 1, 18 * 16 - 1)) {
            assertTrue(extent.advance());
            assertEquals(594, extent.chunks());
            assertEquals(594, stage.forcedChunks());
        }
        assertEquals(0, stage.forcedChunks());
    }

    @Test
    void closingAPartialLoadAbandonsTheUnforcedRemainder() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        int before = stage.forcedChunks();
        try (ShipLoad load = ShipyardLoad.open(stage, FakeShipWorld.OVERWORLD, new ShipKey(1),
                ShipyardLoad.Mode.STREAM, 0, 0, 1023, 1023)) {
            assertFalse(load.advance());
            assertTrue(load.chunks() > 0 && load.chunks() < 4096);
        }
        assertEquals(before, stage.forcedChunks());
    }
}
