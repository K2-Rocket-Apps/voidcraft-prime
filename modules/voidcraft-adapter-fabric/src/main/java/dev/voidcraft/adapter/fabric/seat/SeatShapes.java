package dev.voidcraft.adapter.fabric.seat;

import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A chair's outline and collision, per half and facing: the plinth, the column, the seat pan, the armrests and the
 * foot of the backrest below, the rest of the backrest and the headrest above. Built once; never per query.
 */
final class SeatShapes {

    private static final Map<Direction, VoxelShape> LOWER = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> UPPER = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> LOWER_PICK = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> UPPER_PICK = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            // In model pixels, from the approved design's boxes (scripts/chair_design.py; ADR-0129 Amendment 1).
            LOWER.put(facing, Shapes.or(
                    box(facing, 1.25, 0, 1.25, 14.75, 1, 14.75),
                    box(facing, 6, 1, 6, 10, 5, 10),
                    box(facing, 3, 5, 3, 13, 8, 12.5),
                    box(facing, 0.5, 7.75, 1.25, 3, 9.75, 11.25),
                    box(facing, 13, 7.75, 1.25, 15.5, 9.75, 11.25),
                    box(facing, 2.5, 7, 10, 13.5, 16, 14)));
            UPPER.put(facing, box(facing, 2.5, 0, 10, 13.5, 10, 14));
            LOWER_PICK.put(facing, box(facing, 1, 0, 1, 15, 16, 16));
            UPPER_PICK.put(facing, box(facing, 1, 0, 4, 15, 16, 16));
        }
    }

    private SeatShapes() {
    }

    static VoxelShape seat(Direction facing) {
        return LOWER.get(facing);
    }

    static VoxelShape back(Direction facing) {
        return UPPER.get(facing);
    }

    /**
     * What the crosshair picks on the lower half: the cell less a pixel at each side and the front, so a right-click
     * on the pan, the gap under the armrests or the stem sits the player down. Collision keeps the silhouette.
     */
    static VoxelShape seatPick(Direction facing) {
        return LOWER_PICK.get(facing);
    }

    /** What the crosshair picks on the upper half: the backrest, the headrest and the space over the seat pan. */
    static VoxelShape backPick(Direction facing) {
        return UPPER_PICK.get(facing);
    }

    /**
     * A box drawn for a chair facing north (the occupant looks toward -Z, the back is at +Z), turned to
     * {@code facing} about the cell's vertical centre line.
     */
    private static VoxelShape box(Direction facing, double x0, double y0, double z0, double x1, double y1, double z1) {
        double[] a = turn(facing, x0, z0);
        double[] b = turn(facing, x1, z1);
        return Block.box(Math.min(a[0], b[0]), y0, Math.min(a[1], b[1]), Math.max(a[0], b[0]), y1,
                Math.max(a[1], b[1]));
    }

    private static double[] turn(Direction facing, double x, double z) {
        return switch (facing) {
            case SOUTH -> new double[] {16 - x, 16 - z};
            case WEST -> new double[] {z, 16 - x};
            case EAST -> new double[] {16 - z, x};
            default -> new double[] {x, z};
        };
    }
}
