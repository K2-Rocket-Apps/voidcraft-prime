package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.VsTestShipPlan;
import dev.voidcraft.adapter.vs.VsTestShipSpawn;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue: developer command suite — ship resolution goes through the real {@code ShipDirectory}
 * and reports its exact refusal reason; it never fabricates a handle.
 */
class DevShipsTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @Test
    @DisplayName("resolve returns the live handle for an active ship id")
    void resolveReturnsTheLiveHandle() {
        ShipHandle resolved = DevShips.resolve(harness.context(), harness.ship().value());
        assertEquals(harness.handle(), resolved);
    }

    @Test
    @DisplayName("resolving an unknown ship id is refused with a clear message")
    void resolveUnknownShipIsRefused() {
        DevCommandException refusal = assertThrows(
                DevCommandException.class, () -> DevShips.resolve(harness.context(), 999_999L));
        assertTrue(refusal.getMessage().contains("999999") || refusal.getMessage().contains("SHIP_UNKNOWN"));
    }

    @Test
    @DisplayName("a non-positive ship id is refused before any lookup")
    void nonPositiveShipIdRefused() {
        assertThrows(DevCommandException.class, () -> DevShips.resolve(harness.context(), 0L));
        assertThrows(DevCommandException.class, () -> DevShips.resolve(harness.context(), -1L));
    }

    @Test
    @DisplayName("spawnfixture turns the caller's position and yaw into the exact planned block site")
    void spawnFixturePassesTheSiteThrough() {
        DimensionKey overworld = new DimensionKey("minecraft", "overworld");
        // Yaw 90 is west, which is -x, so the plate's centre is six blocks west of block (100, 100).
        WorldPoint standing = new WorldPoint(100.5, 64.0, 100.5);

        DevShips.spawnFixtureShip(harness.context(), overworld, standing, 90.0f);

        assertEquals(1, harness.shipSpawner().requests().size());
        RecordingShipSpawner.Request request = harness.shipSpawner().requests().get(0);
        assertEquals(overworld, request.dimension());
        assertEquals(new VsTestShipPlan(94, 64, 100), request.plan());
    }

    @Test
    @DisplayName("spawnfixture with explicit coordinates uses them as the plate centre, untouched")
    void spawnFixtureAtUsesExplicitCoordinates() {
        DimensionKey overworld = new DimensionKey("minecraft", "overworld");

        DevShips.spawnFixtureShipAt(harness.context(), overworld, 8, -60, 8);

        RecordingShipSpawner.Request request = harness.shipSpawner().requests().get(0);
        // No standoff and no facing: the console form means exactly where it says.
        assertEquals(new VsTestShipPlan(8, -60, 8), request.plan());
    }

    @Test
    @DisplayName("a non-finite yaw is refused before the engine is reached at all")
    void spawnFixtureRefusesNonFiniteYaw() {
        DevCommandException refusal = assertThrows(DevCommandException.class, () ->
                DevShips.spawnFixtureShip(
                        harness.context(),
                        new DimensionKey("minecraft", "overworld"),
                        new WorldPoint(0.0, 64.0, 0.0),
                        Float.NaN));

        assertTrue(refusal.getMessage().contains("yaw"), refusal.getMessage());
        assertTrue(harness.shipSpawner().requests().isEmpty(), "the engine was reached anyway");
    }

    @Test
    @DisplayName("spawnfixture reports the engine ship id and says the Voidcraft id is not minted yet")
    void spawnFixtureReportsTheEngineShipId() {
        harness.shipSpawner().willReturn(new VsTestShipSpawn(41L, -6, 63, 12, 49, 0));

        String reply = DevShips.spawnFixtureShip(
                harness.context(),
                new DimensionKey("minecraft", "overworld"),
                new WorldPoint(0.0, 63.0, 12.0),
                270.0f);

        assertTrue(reply.contains("41"), reply);
        assertTrue(reply.contains("-6 63 12"), reply);
        assertTrue(reply.contains("49"), reply);
        // The honest part: this command cannot report a Voidcraft ship id, because discovery has
        // not run yet. A reply that printed one would mean something had bypassed discovery.
        assertTrue(reply.contains("ship list"), reply);
    }

    @Test
    @DisplayName("a footprint the engine did not match is reported as a warning, not smoothed over")
    void spawnFixtureWarnsWhenTheEngineTookADifferentFootprint() {
        // 43 of 49 plate cells consumed and 7 blocks taken from outside the plan: what a widened
        // upstream assembler footprint would look like from here.
        harness.shipSpawner().willReturn(new VsTestShipSpawn(41L, 0, 64, 0, 43, 7));

        String reply = DevShips.spawnFixtureShipAt(
                harness.context(), new DimensionKey("minecraft", "overworld"), 0, 64, 0);

        assertTrue(reply.contains("WARNING"), reply);
        assertTrue(reply.contains("43"), reply);
        assertTrue(reply.contains("absorbed"), reply);
    }

    @Test
    @DisplayName("a matching footprint carries no warning")
    void spawnFixtureIsQuietWhenTheEngineMatchedThePlan() {
        harness.shipSpawner().willReturn(new VsTestShipSpawn(41L, 0, 64, 0, 49, 0));

        String reply = DevShips.spawnFixtureShipAt(
                harness.context(), new DimensionKey("minecraft", "overworld"), 0, 64, 0);

        assertTrue(!reply.contains("WARNING"), reply);
    }

    @Test
    @DisplayName("an engine refusal reaches the developer as a refusal, not as an unexpected error")
    void spawnFixtureTranslatesEngineRefusal() {
        harness.shipSpawner().willRefuse("chunk 3, 4 is already Valkyrien Skies shipyard space");

        DevCommandException refusal = assertThrows(DevCommandException.class, () ->
                DevShips.spawnFixtureShip(
                        harness.context(),
                        new DimensionKey("minecraft", "overworld"),
                        new WorldPoint(50.0, 64.0, 70.0),
                        0.0f));

        assertTrue(refusal.getMessage().contains("shipyard space"), refusal.getMessage());
    }
}
