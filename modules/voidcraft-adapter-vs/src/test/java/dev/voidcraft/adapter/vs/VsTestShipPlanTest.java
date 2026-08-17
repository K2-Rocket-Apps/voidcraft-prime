package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
    @DisplayName("the derived plate constants agree with each other and with the footprint they describe")
    void plateMatchesTheAssemblerFootprint() {
        // Deliberately not `assertEquals(3, PLATE_RADIUS)`, which asserts a constant against itself.
        // What is worth pinning is that edge and count stay derived from the radius, so a change to
        // one cannot leave the other reporting the old shape — which is exactly how the reply's block
        // count would start lying. The radius matching upstream's own hard-coded -3..3 loop bounds is
        // not something this test can know; `VsTestShipFixture` checks that against the world after
        // every assembly instead, because only the running engine can answer it.
        assertEquals(2 * VsTestShipPlan.PLATE_RADIUS + 1, VsTestShipPlan.PLATE_EDGE);
        assertEquals(VsTestShipPlan.PLATE_EDGE * VsTestShipPlan.PLATE_EDGE, VsTestShipPlan.PLATE_BLOCK_COUNT);
        assertTrue(VsTestShipPlan.STANDOFF_BLOCKS > VsTestShipPlan.PLATE_RADIUS,
                "the standoff must exceed the radius or the footprint contains the player");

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
    @DisplayName("placement, the site scan, and the rollback all walk the same cells in the same order")
    void everyWalkAgreesOnCellsAndOrder() {
        VsTestShipPlan plan = new VsTestShipPlan(10, 64, -10);

        List<String> plateCells = new ArrayList<>();
        plan.forEachPlateCell((x, y, z) -> plateCells.add(x + "," + y + "," + z));
        assertEquals(VsTestShipPlan.PLATE_BLOCK_COUNT, plateCells.size());
        assertEquals(plateCells.size(), Set.copyOf(plateCells).size(), "a cell was visited twice");

        // The rollback's correctness rests entirely on this: capture and restore share this walk, so
        // the state recorded for a cell is the state written back to that same cell. If the order
        // were allowed to differ between the two, a rollback would put a developer's terrain back
        // rotated ninety degrees and nothing would notice.
        List<String> siteCells = new ArrayList<>();
        plan.forEachSiteCell(plan.clearanceTopY(), (x, y, z) -> siteCells.add(x + "," + y + "," + z));
        assertEquals(
                VsTestShipPlan.PLATE_BLOCK_COUNT * (VsTestShipPlan.HEADROOM_LAYERS + 1),
                siteCells.size());
        assertEquals(siteCells.size(), Set.copyOf(siteCells).size(), "a cell was visited twice");

        // Ascending y within a column, so a two-block plant's lower half is put back first.
        assertEquals("7,64,-13", siteCells.get(0));
        assertEquals("7,65,-13", siteCells.get(1));
        assertEquals("7,66,-13", siteCells.get(2));

        // The plate's own layer is exactly the first cell of each column, which is what makes the two
        // walks describe the same footprint.
        List<String> plateFromSite = new ArrayList<>();
        plan.forEachSiteCell(plan.centreY(), (x, y, z) -> plateFromSite.add(x + "," + y + "," + z));
        assertEquals(plateCells, plateFromSite);
    }

    @Test
    @DisplayName("the ring is exactly the cells one block outside the plate, and never inside it")
    void ringSurroundsThePlateWithoutOverlappingIt() {
        VsTestShipPlan plan = new VsTestShipPlan(0, 64, 0);
        List<String> ring = new ArrayList<>();
        plan.forEachRingCell((x, y, z) -> {
            assertFalse(plan.contains(x, y, z), "ring cell " + x + "," + y + "," + z + " is inside the plate");
            assertEquals(plan.centreY(), y, "the ring must stay on the plate's own layer");
            ring.add(x + "," + y + "," + z);
        });
        // A 9x9 square minus the 7x7 plate.
        assertEquals(81 - 49, ring.size());
        assertEquals(ring.size(), Set.copyOf(ring).size(), "a ring cell was visited twice");
    }

    @Test
    @DisplayName("build height is inclusive at the floor and exclusive at the ceiling, headroom aside")
    void buildHeightBoundsAreInclusiveBelowAndExclusiveAbove() {
        // Overworld limits as Minecraft reports them: -64 is buildable, 320 is the exclusive limit.
        assertTrue(new VsTestShipPlan(0, -64, 0).isInsideBuildHeight(-64, 320));
        assertFalse(new VsTestShipPlan(0, -65, 0).isInsideBuildHeight(-64, 320));
        assertTrue(new VsTestShipPlan(0, 319, 0).isInsideBuildHeight(-64, 320));
        assertFalse(new VsTestShipPlan(0, 320, 0).isInsideBuildHeight(-64, 320));

        // Headroom must not turn into a build-height refusal: a plate at 318 needs y 319 and 320, and
        // 320 does not exist, but the plate itself fits and the assembler needs no space above it.
        assertTrue(new VsTestShipPlan(0, 318, 0).isInsideBuildHeight(-64, 320));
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
