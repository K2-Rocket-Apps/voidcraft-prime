package dev.voidcraft.model.space;

/**
 * Which of the six block faces a placed block points along, on the block grid it sits in.
 *
 * <p>{@link CoordinateSpace#BLOCK} has a direction as well as a coordinate, and this is it.
 * {@link BlockCell} names the integer cell; this names the axis a block placed in that cell was
 * oriented along. Both are block-space values: a facing is not a {@link ModelVector} and does not
 * pretend to be one, because the whole point of ADR-0006's coordinate discipline is that the step
 * from a block grid to ship-local model axes is a conversion somebody performed rather than an
 * assumption somebody made. {@link BlockFacingAxes} is that conversion.
 *
 * <p>Deliberately not a Minecraft {@code Direction}. This module names no Minecraft type, and the
 * platform adapter that does owns the mapping and proves it against Minecraft's own enum rather
 * than against a second copy of the author's belief — the same reasoning
 * {@code VsTestShipPlanDirectionParityTest} already applies to the yaw-to-cardinal snap.
 *
 * <p>The six constants are declared in Minecraft's own declaration order. Nothing here depends on
 * the ordinals, and no conversion may: the platform mapping is an explicit per-constant switch, so
 * a reordering upstream would be a compile error rather than a fleet that flies sideways.
 */
public enum BlockFacing {

    /** Toward negative y. */
    DOWN(0, -1, 0),

    /** Toward positive y. */
    UP(0, 1, 0),

    /** Toward negative z. */
    NORTH(0, 0, -1),

    /** Toward positive z. */
    SOUTH(0, 0, 1),

    /** Toward negative x. */
    WEST(-1, 0, 0),

    /** Toward positive x. */
    EAST(1, 0, 0);

    private final int stepX;
    private final int stepY;
    private final int stepZ;

    BlockFacing(int stepX, int stepY, int stepZ) {
        this.stepX = stepX;
        this.stepY = stepY;
        this.stepZ = stepZ;
    }

    /**
     * The whole-cell step along x taken by moving one cell in this direction.
     *
     * @return -1, 0, or 1
     */
    public int stepX() {
        return stepX;
    }

    /**
     * The whole-cell step along y taken by moving one cell in this direction.
     *
     * @return -1, 0, or 1
     */
    public int stepY() {
        return stepY;
    }

    /**
     * The whole-cell step along z taken by moving one cell in this direction.
     *
     * @return -1, 0, or 1
     */
    public int stepZ() {
        return stepZ;
    }

    /**
     * The facing pointing the other way.
     *
     * @return the opposite facing
     */
    public BlockFacing opposite() {
        return switch (this) {
            case DOWN -> UP;
            case UP -> DOWN;
            case NORTH -> SOUTH;
            case SOUTH -> NORTH;
            case WEST -> EAST;
            case EAST -> WEST;
        };
    }

    /**
     * The cell one step along this facing from {@code cell}.
     *
     * @param cell the cell to step from
     * @return the neighbouring cell
     */
    public BlockCell neighbourOf(BlockCell cell) {
        return cell.offset(stepX, stepY, stepZ);
    }

    /**
     * The facing whose steps are exactly these, for a platform mapping to resolve against.
     *
     * <p>Exists so a parity test can ask Minecraft for a direction's own steps and get back the
     * constant this enum uses for it, rather than asserting a hand-written table against the
     * table it was copied from.
     *
     * @param stepX -1, 0, or 1
     * @param stepY -1, 0, or 1
     * @param stepZ -1, 0, or 1
     * @return the matching facing
     * @throws IllegalArgumentException when the steps name no single face
     */
    public static BlockFacing ofSteps(int stepX, int stepY, int stepZ) {
        for (BlockFacing facing : values()) {
            if (facing.stepX == stepX && facing.stepY == stepY && facing.stepZ == stepZ) {
                return facing;
            }
        }
        throw new IllegalArgumentException(
                "(" + stepX + ", " + stepY + ", " + stepZ + ") is not one of the six block faces");
    }
}
