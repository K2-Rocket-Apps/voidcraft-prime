package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Developer test-ship fixture — the placement rule is the part that turns a player's position into
 * world block coordinates, so it is the part where a coordinate mistake would quietly build a plate
 * inside somebody's floor. These tests pin it without a game runtime.
 */
class VsTestShipPlanTest {

    private static final WorldPoint STANDING = new WorldPoint(100.5, 64.0, 200.5);

    @Test
    @DisplayName("the plate is the seven-by-seven single layer the assembler item actually consumes")
    void plateMatchesTheAssemblerFootprint() {
        assertEquals(3, VsTestShipPlan.PLATE_RADIUS);
        assertEquals(7, VsTestShipPlan.PLATE_EDGE);
        assertEquals(49, VsTestShipPlan.PLATE_BLOCK_COUNT);

        VsTestShipPlan plan = new VsTestShipPlan(0, 64, 0);
        assertEquals(-3, plan.minX());
        assertEquals(3, plan.maxX());
        assertEquals(-3, plan.minZ());
        assertEquals(3, plan.maxZ());
        int cells = 0;
        for (int x = plan.minX(); x <= plan.maxX(); x++) {
            for (int z = plan.minZ(); z <= plan.maxZ(); z++) {
                cells++;
            }
        }
        assertEquals(VsTestShipPlan.PLATE_BLOCK_COUNT, cells);
    }

    @Test
    @DisplayName("yaw snaps to a cardinal using Minecraft's own convention: 0 south, 90 west, 180 north, 270 east")
    void yawSnapsToMinecraftCardinals() {
        int standoff = VsTestShipPlan.STANDOFF_BLOCKS;

        // 0 degrees is south, which is +z.
        assertEquals(
                new VsTestShipPlan(100, 64, 200 + standoff),
                VsTestShipPlan.inFrontOf(STANDING, 0.0f));
        // 90 degrees is west, which is -x.
        assertEquals(
                new VsTestShipPlan(100 - standoff, 64, 200),
                VsTestShipPlan.inFrontOf(STANDING, 90.0f));
        // 180 degrees is north, which is -z.
        assertEquals(
                new VsTestShipPlan(100, 64, 200 - standoff),
                VsTestShipPlan.inFrontOf(STANDING, 180.0f));
        // 270 degrees is east, which is +x.
        assertEquals(
                new VsTestShipPlan(100 + standoff, 64, 200),
                VsTestShipPlan.inFrontOf(STANDING, 270.0f));
    }

    @Test
    @DisplayName("yaw rounds to the nearest quarter turn and wraps, including negative yaws")
    void yawRoundsAndWraps() {
        // Minecraft reports yaw unbounded and often negative; -90 is the same facing as 270 (east).
        assertEquals(
                VsTestShipPlan.inFrontOf(STANDING, 270.0f),
                VsTestShipPlan.inFrontOf(STANDING, -90.0f));
        assertEquals(
                VsTestShipPlan.inFrontOf(STANDING, 0.0f),
                VsTestShipPlan.inFrontOf(STANDING, 720.0f));
        // 44 degrees still rounds to south; 46 tips over into west.
        assertEquals(
                VsTestShipPlan.inFrontOf(STANDING, 0.0f),
                VsTestShipPlan.inFrontOf(STANDING, 44.0f));
        assertEquals(
                VsTestShipPlan.inFrontOf(STANDING, 90.0f),
                VsTestShipPlan.inFrontOf(STANDING, 46.0f));
    }

    @Test
    @DisplayName("the standoff always clears the player's own block, on every cardinal")
    void theFootprintNeverContainsThePlayer() {
        for (float yaw = -360.0f; yaw <= 360.0f; yaw += 15.0f) {
            VsTestShipPlan plan = VsTestShipPlan.inFrontOf(STANDING, yaw);
            assertFalse(plan.contains(100, 64, 200), "footprint swallowed the player at yaw " + yaw);
        }
    }

    @Test
    @DisplayName("a position is floored to its block, so a player at x=-0.5 stands in block -1")
    void positionIsFlooredNotTruncated() {
        VsTestShipPlan plan = VsTestShipPlan.inFrontOf(new WorldPoint(-0.5, -60.7, -0.5), 0.0f);
        assertEquals(-1, plan.centreX());
        assertEquals(-61, plan.centreY());
        assertEquals(-1 + VsTestShipPlan.STANDOFF_BLOCKS, plan.centreZ());
    }

    @Test
    @DisplayName("chunk coordinates use an arithmetic shift, so negative blocks land in negative chunks")
    void negativeBlocksMapToNegativeChunks() {
        VsTestShipPlan plan = new VsTestShipPlan(0, 64, 0);
        // x spans -3..3, which straddles the chunk boundary at 0.
        assertEquals(-1, plan.minChunkX());
        assertEquals(0, plan.maxChunkX());
        assertEquals(-1, plan.minChunkZ());
        assertEquals(0, plan.maxChunkZ());

        VsTestShipPlan inside = new VsTestShipPlan(8, 64, 8);
        assertEquals(0, inside.minChunkX());
        assertEquals(0, inside.maxChunkX());

        VsTestShipPlan far = new VsTestShipPlan(-100, 64, -100);
        // -103 >> 4 is -7 and -97 >> 4 is -7: both blocks are in chunk -7.
        assertEquals(-7, far.minChunkX());
        assertEquals(-7, far.maxChunkX());
    }

    @Test
    @DisplayName("the clearance layer is above the plate, never below it")
    void clearanceIsAboveThePlate() {
        VsTestShipPlan plan = new VsTestShipPlan(0, 64, 0);
        assertEquals(64 + VsTestShipPlan.HEADROOM_LAYERS, plan.clearanceTopY());
        assertTrue(plan.clearanceTopY() > plan.centreY());
    }

    @Test
    @DisplayName("contains is layer-exact: the block above the deck is not part of the ship")
    void containsIsLayerExact() {
        VsTestShipPlan plan = new VsTestShipPlan(10, 64, 10);
        assertTrue(plan.contains(10, 64, 10));
        assertTrue(plan.contains(13, 64, 7));
        assertFalse(plan.contains(14, 64, 10));
        assertFalse(plan.contains(10, 65, 10));
        assertFalse(plan.contains(10, 63, 10));
    }

    @Test
    @DisplayName("a coordinate too large for a block index is refused, not left to overflow")
    void outOfRangeCoordinateIsRefused() {
        // WorldPoint guarantees finite, not bounded. Without the explicit check this became an
        // ArithmeticException from Math.toIntExact, which the command tree reports as an
        // "unexpected error" — a real refusal dressed up as a bug.
        VsTestShipSpawnException refusal = assertThrows(VsTestShipSpawnException.class, () ->
                VsTestShipPlan.inFrontOf(new WorldPoint(1e18, 64.0, 0.0), 0.0f));
        assertTrue(refusal.getMessage().contains("outside any Minecraft world"), refusal.getMessage());

        assertThrows(VsTestShipSpawnException.class, () ->
                VsTestShipPlan.inFrontOf(new WorldPoint(0.0, -1e18, 0.0), 0.0f));
        assertThrows(VsTestShipSpawnException.class, () ->
                VsTestShipPlan.inFrontOf(new WorldPoint(0.0, 64.0, 1e18), 0.0f));
    }

    @Test
    @DisplayName("a non-finite yaw is refused rather than producing a nonsense site")
    void nonFiniteYawIsRefused() {
        assertThrows(VsTestShipSpawnException.class, () ->
                VsTestShipPlan.inFrontOf(STANDING, Float.NaN));
        assertThrows(VsTestShipSpawnException.class, () ->
                VsTestShipPlan.inFrontOf(STANDING, Float.POSITIVE_INFINITY));
    }
}
