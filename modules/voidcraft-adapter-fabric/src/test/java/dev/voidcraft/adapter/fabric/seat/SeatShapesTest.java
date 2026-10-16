package dev.voidcraft.adapter.fabric.seat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintStream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The owner found sitting needed a precise click: the crosshair now picks most of the chair's cells. */
class SeatShapesTest {

    @BeforeAll
    static void bootstrapVanilla() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    private static boolean holds(VoxelShape shape, double x, double y, double z) {
        for (AABB box : shape.toAabbs()) {
            if (x >= box.minX && x <= box.maxX && y >= box.minY && y <= box.maxY && z >= box.minZ && z <= box.maxZ) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("a click over the pan, under the armrests or on the stem picks the chair, for every facing")
    void theWholeChairIsClickable() {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            VoxelShape lower = SeatShapes.seatPick(facing);
            VoxelShape upper = SeatShapes.backPick(facing);
            assertTrue(holds(lower, 0.5, 0.75, 0.5), facing + ": just over the pan");
            assertTrue(holds(lower, 0.5, 0.25, 0.5), facing + ": beside the stem");
            assertTrue(holds(lower, 0.1, 0.65, 0.5), facing + ": under an armrest");
            assertTrue(holds(upper, 0.5, 0.2, 0.5), facing + ": the space over the pan, in the upper cell");
        }
    }

    @Test
    @DisplayName("collision is still the chair's silhouette: nothing stands in the air over the pan")
    void collisionKeepsTheSilhouette() {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            assertFalse(holds(SeatShapes.seat(facing), 0.5, 0.75, 0.5), facing + ": over the pan is open");
            assertFalse(holds(SeatShapes.back(facing), 0.5, 0.2, 0.5), facing + ": over the pan, upper cell, is open");
        }
    }
}
