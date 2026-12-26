package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.space.WorldPoint;

/**
 * Where the plate a ship starts from is built, and how big it is. Scenarios, matches, declared vessels and the
 * developer's own test plate all begin with one.
 *
 * <p>Pure integer geometry over world block coordinates. It names no Minecraft and no Valkyrien
 * Skies type, which is what lets the placement rule — the part most likely to be wrong, and the
 * part a reviewer most wants to check — be unit tested in a plain JVM instead of only inside a
 * running game.
 *
 * <h2>The shape is the assembler item's shape, not a choice</h2>
 *
 * <p>{@code valkyrienskies:ship_assembler} takes the seven-by-seven horizontal square centred on
 * the block that was clicked, on that block's own y layer, and nothing else. {@link #PLATE_RADIUS}
 * and {@link #PLATE_EDGE} therefore describe what the engine will do, not a size this class picked;
 * building a taller stack would leave every block above the clicked layer behind in the world.
 * ADR-0005's Issue&nbsp;#5 fixture is the same 7x7x1 plate for the same reason.
 *
 * <h2>Why it is placed in front of the player rather than under them</h2>
 *
 * <p>The plate is built at the player's own feet layer, {@link #STANDOFF_BLOCKS} blocks along the
 * direction they are facing, snapped to a cardinal. Feet layer means the finished ship rests on the
 * same ground the player is standing on, so it is one step up onto the deck rather than a drop test.
 * The standoff means the footprint cannot contain the player: the plate spans 3 to 9 blocks along
 * the facing axis, and the player is at 0.
 *
 * <p>The snap uses Minecraft's own rule for turning a yaw into a facing — round to the nearest 90
 * degrees, with 0 degrees pointing south (+z), 90 west (-x), 180 north (-z), and 270 east (+x) —
 * so a developer standing in the same place looking the same way always gets the same plate. Yaw is
 * used rather than a look vector because a player looking straight down has a look vector with no
 * horizontal component at all, and a fixture that silently defaults to an arbitrary axis when the
 * camera tips past vertical is not deterministic.
 *
 * <p>That the reimplementation agrees with Minecraft is checked against the real
 * {@code Direction.fromYRot} by {@code ShipPlatePlanDirectionParityTest}, not against a table of the
 * same belief written twice. This class stays free of Minecraft types; that test does not have to.
 *
 * <h2>One iteration order, used by everything</h2>
 *
 * <p>Placement, the site scan, the rollback capture, and the rollback itself all walk their cells
 * through the visitors below rather than each writing their own nested loops. That is not tidiness:
 * a capture that walked x-then-z while the restore walked z-then-x would put a developer's terrain
 * back rotated ninety degrees, and a placement loop that drifted from the capture loop would write
 * blocks nobody recorded. Sharing the walk makes those disagreements unrepresentable instead of
 * merely untested.
 */
public record ShipPlatePlan(int centreX, int centreY, int centreZ) {

    /**
     * Half the plate's edge, in blocks, excluding the centre block.
     *
     * <p>Three, because {@code ShipAssemblerItem} iterates its offsets over {@code -3..3} on both
     * horizontal axes. Changing this number here would not change what the engine assembles.
     */
    public static final int PLATE_RADIUS = 3;

    /** The plate's full edge length in blocks: seven. */
    public static final int PLATE_EDGE = 2 * PLATE_RADIUS + 1;

    /** How many blocks the plate contains: forty-nine. */
    public static final int PLATE_BLOCK_COUNT = PLATE_EDGE * PLATE_EDGE;

    /**
     * How far from the player, along their facing, the plate's centre sits.
     *
     * <p>Six: far enough that the seven-wide footprint (which reaches back three blocks) clears the
     * player entirely, close enough to be in front of them when they look up from the chat box.
     */
    public static final int STANDOFF_BLOCKS = 6;

    /** How many block layers above the plate must be clear for a player to stand on the deck. */
    public static final int HEADROOM_LAYERS = 2;

    /**
     * The plate for a player standing at {@code origin} and facing {@code yawDegrees}.
     *
     * @param origin the player's position; its y is floored to the block layer their feet are in
     * @param yawDegrees the player's yaw, in Minecraft's convention (0 is south, increasing
     *     clockwise)
     * @return the plan
     * @throws ShipPlateException when the yaw is not a finite number
     */
    public static ShipPlatePlan inFrontOf(WorldPoint origin, float yawDegrees) {
        if (!Float.isFinite(yawDegrees)) {
            throw new ShipPlateException("cannot place a test ship for a non-finite yaw " + yawDegrees);
        }
        // Minecraft's own Direction.fromYRot: round the yaw to the nearest quarter turn, then index
        // {south, west, north, east}. Reimplemented rather than called so this class stays free of
        // Minecraft types, and checked against the real Direction.fromYRot by
        // ShipPlatePlanDirectionParityTest — which can name Minecraft where this class cannot.
        int stepX = facingStepX(yawDegrees);
        int stepZ = facingStepZ(yawDegrees);
        return new ShipPlatePlan(
                blockOf(origin.x(), "x") + stepX * STANDOFF_BLOCKS,
                blockOf(origin.y(), "y"),
                blockOf(origin.z(), "z") + stepZ * STANDOFF_BLOCKS);
    }

    /**
     * The block a coordinate is inside.
     *
     * <p>Floor, not truncation: a player at x = -0.5 is standing in block -1, and {@code (int) -0.5}
     * would say block 0 — a whole block east of where they are, and the sign of the error flips at
     * the origin, which is exactly the kind of mistake that only shows up in one quadrant of a world.
     *
     * <p>{@link WorldPoint} guarantees finite but not bounded, so a coordinate too large for a block
     * index is refused here rather than being allowed to surface later as an
     * {@code ArithmeticException} the command would report as an unexpected internal error.
     */
    private static int blockOf(double coordinate, String axis) {
        double floored = Math.floor(coordinate);
        if (floored < Integer.MIN_VALUE || floored > Integer.MAX_VALUE) {
            throw new ShipPlateException(
                    "the " + axis + " coordinate " + coordinate + " is outside any Minecraft world");
        }
        return (int) floored;
    }

    /** Somewhere to send a block position without naming a Minecraft type. */
    @FunctionalInterface
    public interface CellVisitor {

        /**
         * Receives one world block position.
         *
         * @param x world x
         * @param y world y
         * @param z world z
         */
        void visit(int x, int y, int z);
    }

    /** Minecraft's quarter-turn rounding, as a pure function of yaw: 0 south, 1 west, 2 north, 3 east. */
    private static int quadrantOf(float yawDegrees) {
        return Math.floorMod((int) Math.floor(yawDegrees / 90.0 + 0.5), 4);
    }

    /**
     * The east step this yaw selects: -1, 0, or +1. Exposed so a test can compare it against
     * Minecraft's own {@code Direction.fromYRot(yaw).getStepX()}.
     *
     * @param yawDegrees the yaw
     * @return the x component of the snapped facing
     */
    public static int facingStepX(float yawDegrees) {
        return switch (quadrantOf(yawDegrees)) {
            case 1 -> -1;
            case 3 -> 1;
            default -> 0;
        };
    }

    /**
     * The south step this yaw selects: -1, 0, or +1.
     *
     * @param yawDegrees the yaw
     * @return the z component of the snapped facing
     */
    public static int facingStepZ(float yawDegrees) {
        return switch (quadrantOf(yawDegrees)) {
            case 0 -> 1;
            case 2 -> -1;
            default -> 0;
        };
    }

    /**
     * Every cell of the plate itself, in a fixed order.
     *
     * @param visitor receives each cell
     */
    public void forEachPlateCell(CellVisitor visitor) {
        for (int x = minX(); x <= maxX(); x++) {
            for (int z = minZ(); z <= maxZ(); z++) {
                visitor.visit(x, centreY(), z);
            }
        }
    }

    /**
     * Every cell of the plate and of the headroom above it, in a fixed order, ascending in y.
     *
     * <p>Ascending y matters for the rollback specifically: a two-block plant has to have its lower
     * half back before its upper half will stay.
     *
     * @param topY the highest layer to include, inclusive; below {@code centreY} visits nothing
     * @param visitor receives each cell
     */
    public void forEachSiteCell(int topY, CellVisitor visitor) {
        for (int x = minX(); x <= maxX(); x++) {
            for (int z = minZ(); z <= maxZ(); z++) {
                for (int y = centreY(); y <= topY; y++) {
                    visitor.visit(x, y, z);
                }
            }
        }
    }

    /**
     * The ring of cells one block outside the plate, on the plate's own layer.
     *
     * <p>The evidence that the engine's hard-coded footprint still matches this one: nothing in
     * this ring should change when the assembler runs.
     *
     * @param visitor receives each cell
     */
    public void forEachRingCell(CellVisitor visitor) {
        for (int x = minX() - 1; x <= maxX() + 1; x++) {
            for (int z = minZ() - 1; z <= maxZ() + 1; z++) {
                if (!contains(x, centreY(), z)) {
                    visitor.visit(x, centreY(), z);
                }
            }
        }
    }

    /**
     * Whether the plate's own layer is inside a world's buildable range.
     *
     * <p>Only the plate's layer, deliberately: the assembler needs no space above the blocks it
     * consumes, so headroom is a convenience and must not become a build-height refusal.
     *
     * @param minBuildHeight the world's lowest buildable y, inclusive
     * @param maxBuildHeight the world's build height limit, exclusive, as Minecraft reports it
     * @return true when a plate can exist at this layer
     */
    public boolean isInsideBuildHeight(int minBuildHeight, int maxBuildHeight) {
        return centreY >= minBuildHeight && centreY < maxBuildHeight;
    }

    /**
     * The lowest world x the plate occupies.
     *
     * @return the west edge, inclusive
     */
    public int minX() {
        return centreX - PLATE_RADIUS;
    }

    /**
     * The highest world x the plate occupies.
     *
     * @return the east edge, inclusive
     */
    public int maxX() {
        return centreX + PLATE_RADIUS;
    }

    /**
     * The lowest world z the plate occupies.
     *
     * @return the north edge, inclusive
     */
    public int minZ() {
        return centreZ - PLATE_RADIUS;
    }

    /**
     * The highest world z the plate occupies.
     *
     * @return the south edge, inclusive
     */
    public int maxZ() {
        return centreZ + PLATE_RADIUS;
    }

    /**
     * The highest world y that must be clear above the plate for a player to stand on it.
     *
     * @return the topmost clearance layer, inclusive
     */
    public int clearanceTopY() {
        return centreY + HEADROOM_LAYERS;
    }

    /**
     * The lowest chunk x the plate touches.
     *
     * <p>An arithmetic shift, not a division: {@code -1 / 16} is 0 and would claim block x of -1
     * lives in chunk 0, while {@code -1 >> 4} is -1, which is the chunk it is actually in.
     *
     * @return the west-most chunk x, inclusive
     */
    public int minChunkX() {
        return minX() >> 4;
    }

    /**
     * The highest chunk x the plate touches.
     *
     * @return the east-most chunk x, inclusive
     */
    public int maxChunkX() {
        return maxX() >> 4;
    }

    /**
     * The lowest chunk z the plate touches.
     *
     * @return the north-most chunk z, inclusive
     */
    public int minChunkZ() {
        return minZ() >> 4;
    }

    /**
     * The highest chunk z the plate touches.
     *
     * @return the south-most chunk z, inclusive
     */
    public int maxChunkZ() {
        return maxZ() >> 4;
    }

    /**
     * Whether a world block position lies inside the plate's own layer and footprint.
     *
     * @param x world x
     * @param y world y
     * @param z world z
     * @return true when that block is one of the plate's own
     */
    public boolean contains(int x, int y, int z) {
        return y == centreY && x >= minX() && x <= maxX() && z >= minZ() && z <= maxZ();
    }
}
