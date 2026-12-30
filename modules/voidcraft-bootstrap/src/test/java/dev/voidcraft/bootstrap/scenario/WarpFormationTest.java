package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@code scenario warp <n>}'s arrowhead (the owner, 2026-12-28), in the lane's frame: the player's own ship at its back
 * point, the others ahead, left and right, and never two near enough to touch while each turns in place onto the lane.
 */
class WarpFormationTest {

    @Test
    void theShortCommandsLimitIsTheFormationsOwn() {
        // "/voidcraftdev warp 8" is refused by the command with "1 to 7 ships" before the scenario is asked.
        assertEquals(WarpFormation.MAX_SHIPS, dev.voidcraft.application.devcommand.WarpShortForm.MAX_SHIPS);
        assertEquals(WarpScenario.SIZE.min(), dev.voidcraft.application.devcommand.WarpShortForm.MIN_SHIPS);
        assertEquals(WarpScenario.SIZE.max(), dev.voidcraft.application.devcommand.WarpShortForm.MAX_SHIPS);
    }

    /** The Endeavour's footprint relative to her plate, as {@link WarpScenario#FOOTPRINT} has it. */
    private static final BlockRegion FOOTPRINT = BlockRegion.between(new BlockCell(-14, 0, -22),
            new BlockCell(14, 24, 34));

    @Test
    void thePlacesAreTheArrowheadTheOwnerAskedFor() {
        assertEquals(new WarpFormation.Place(0, 0, 0), WarpFormation.place(0));
        assertEquals(new WarpFormation.Place(90, 12, 60), WarpFormation.place(1));
        assertEquals(new WarpFormation.Place(-90, 12, 60), WarpFormation.place(2));
        assertEquals(new WarpFormation.Place(180, -12, 120), WarpFormation.place(3));
        assertEquals(new WarpFormation.Place(-180, -12, 120), WarpFormation.place(4));
        assertEquals(new WarpFormation.Place(270, 12, 180), WarpFormation.place(5));
        assertEquals(new WarpFormation.Place(-270, 12, 180), WarpFormation.place(6));
        assertThrows(IllegalArgumentException.class, () -> WarpFormation.place(7));
    }

    @Test
    void aheadAndLeftAreTheLanes() {
        // Down a lane heading south, ahead is +z and her left is east (+x); heading east, ahead is +x and left north.
        BlockCell south = WarpFormation.cell(1, 0, 1);
        assertEquals(new BlockCell(90, 12, 60), south);
        BlockCell east = WarpFormation.cell(1, 1, 0);
        assertEquals(new BlockCell(60, 12, -90), east);
        // Any heading: the offset projected onto the lane and its left is the place.
        double yaw = Math.toRadians(33);
        double lx = Math.sin(yaw);
        double lz = Math.cos(yaw);
        for (int i = 0; i < WarpFormation.MAX_SHIPS; i++) {
            double[] at = WarpFormation.offset(i, lx * 5, lz * 5);
            WarpFormation.Place place = WarpFormation.place(i);
            assertEquals(place.ahead(), at[0] * lx + at[2] * lz, 1e-9);
            assertEquals(place.left(), at[0] * lz - at[2] * lx, 1e-9);
            assertEquals(place.up(), at[1], 1e-9);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4, 5, 6, 7})
    void noTwoTouchWhileTheyTurnOntoTheLaneAtAnyHeading(int count) {
        double sweep = WarpFormation.turnRadius(FOOTPRINT);
        // The Endeavour's plan is 29 by 57 blocks: about 32 m from its middle to a corner, and room for her pivot.
        assertTrue(sweep > 40 && sweep < 45, () -> "turn radius " + sweep);
        for (int degrees = 0; degrees < 360; degrees += 5) {
            double yaw = Math.toRadians(degrees);
            List<BlockCell> cells = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                cells.add(WarpFormation.cell(i, Math.sin(yaw), Math.cos(yaw)));
            }
            for (int a = 0; a < count; a++) {
                for (int b = a + 1; b < count; b++) {
                    double apart = Math.hypot(cells.get(a).x() - cells.get(b).x(), cells.get(a).z() - cells.get(b).z());
                    int first = a;
                    int second = b;
                    int at = degrees;
                    // Each sweeps a circle round where she turns, and the two circles stay apart by 20 m or more.
                    assertTrue(apart - 2 * sweep >= 20, () -> "ships " + first + " and " + second + " at heading "
                            + at + " are " + apart + " m apart, sweeping " + sweep + " m each");
                }
            }
        }
    }

    @Test
    void herTurningPointIsWhereTheTurnRadiusAssumesFromHerOwnBlocks() {
        // Review, 2026-12-28: turnRadius assumes she turns within PIVOT_SLACK of her footprint's middle. She turns
        // about her centre of mass (a torque on a free body during the charge; the engage turn keeps her model anchor,
        // which Valkyrien Skies keeps at her centre of mass, still). Shown here from the blueprint she is built from:
        // every block is inside the footprint the scenario reserves, and her centre of mass, whether Voidcraft's blocks
        // or the vanilla ones are the heavier (any weighting between the two lies on the segment between these two
        // ends), is within the slack of the middle, and every block corner within the turn radius of it.
        Map<BlockCell, Blueprint.Placement> blocks = EndeavourHull.blueprint().blocks();
        assertTrue(blocks.size() > 1_000, () -> "her blocks: " + blocks.size());
        double middleX = (FOOTPRINT.min().x() + FOOTPRINT.max().x() + 1) / 2.0;
        double middleZ = (FOOTPRINT.min().z() + FOOTPRINT.max().z() + 1) / 2.0;
        double sweep = WarpFormation.turnRadius(FOOTPRINT);
        for (BlockCell cell : blocks.keySet()) {
            assertTrue(FOOTPRINT.contains(cell), () -> cell + " is outside WarpScenario.FOOTPRINT");
        }
        for (Boolean voidcraftHeavier : new Boolean[] {null, true, false}) {
            double sumX = 0;
            double sumZ = 0;
            double mass = 0;
            for (Map.Entry<BlockCell, Blueprint.Placement> block : blocks.entrySet()) {
                boolean ours = "voidcraft".equals(block.getValue().type().namespace());
                double m = voidcraftHeavier == null || voidcraftHeavier == ours ? 1 : 1e-6;
                sumX += m * (block.getKey().x() + 0.5);
                sumZ += m * (block.getKey().z() + 0.5);
                mass += m;
            }
            double comX = sumX / mass;
            double comZ = sumZ / mass;
            double off = Math.hypot(comX - middleX, comZ - middleZ);
            Boolean weighting = voidcraftHeavier;
            assertTrue(off <= WarpFormation.PIVOT_SLACK, () -> weighting + ": her centre of mass is " + off
                    + " m from the middle of her footprint");
            double farthest = 0;
            for (BlockCell cell : blocks.keySet()) {
                for (int cx = 0; cx <= 1; cx++) {
                    for (int cz = 0; cz <= 1; cz++) {
                        farthest = Math.max(farthest, Math.hypot(cell.x() + cx - comX, cell.z() + cz - comZ));
                    }
                }
            }
            double reach = farthest;
            assertTrue(reach <= sweep, () -> weighting + ": a block corner " + reach + " m from where she turns, past "
                    + sweep);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4, 5, 6, 7})
    void theWatcherHasTheWholeFormationInASeventyDegreeView(int count) {
        double yaw = Math.toRadians(-70);
        double lx = Math.sin(yaw);
        double lz = Math.cos(yaw);
        WorldPoint lead = new WorldPoint(600.5, 66, 40_014.5);
        List<WorldPoint> ships = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            double[] at = WarpFormation.offset(i, lx, lz);
            ships.add(new WorldPoint(lead.x() + at[0], lead.y() + at[1], lead.z() + at[2]));
        }
        for (boolean leaving : new boolean[] {true, false}) {
            List<WorldPoint> eye = WarpFormation.eye(ships, lx, lz, leaving);
            WorldPoint from = eye.get(0);
            WorldPoint at = eye.get(1);
            double length = Math.sqrt(sq(at.x() - from.x()) + sq(at.y() - from.y()) + sq(at.z() - from.z()));
            double[] look = {(at.x() - from.x()) / length, (at.y() - from.y()) / length, (at.z() - from.z()) / length};
            assertTrue(WarpFormation.holds(from, look, ships), () -> count + " ships, leaving " + eye);
            // Behind them when they leave, ahead of them when they come, and above.
            double along = (at.x() - from.x()) * lx + (at.z() - from.z()) * lz;
            assertTrue(leaving ? along > 0 : along < 0, () -> "along " + along);
            assertTrue(from.y() > at.y());
            // As near as holds them: five metres nearer does not.
            WorldPoint nearer = new WorldPoint(from.x() + look[0] * 5, from.y() + look[1] * 5,
                    from.z() + look[2] * 5);
            assertTrue(length <= 25 || !WarpFormation.holds(nearer, look, ships), () -> "not the nearest: " + eye);
        }
    }

    private static double sq(double v) {
        return v * v;
    }
}
