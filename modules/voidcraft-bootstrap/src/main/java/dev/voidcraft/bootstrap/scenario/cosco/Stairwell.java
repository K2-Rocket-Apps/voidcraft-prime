package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;

/**
 * A switchback stairwell connecting every deck between two floors: walkable with no lift.
 *
 * <p>Two lanes run fore and aft ({@code x = lane} and {@code lane + 1}) between landings at both
 * ends. From each deck one lane climbs a flight of four stairs to the landing at the far end of the
 * next deck up — lane {@code lane} forward from the aft landing, lane {@code lane + 1} aft from the
 * forward landing — alternating deck by deck. The other lane's floor is left open over its flight, so
 * whoever climbs the flight below has headroom; the climbing lane's floor stays, because its stairs
 * stand on it.
 *
 * <pre>
 *   z0−2  z0−1 z0 | z0+1 … z0+4 | z0+5 z0+6  z0+7
 *   wall  landing |   flight    |  landing   wall
 * </pre>
 *
 * <p>Doorways open onto each deck either through both end walls or through one side wall at both
 * landings, whichever meets that deck's corridor.
 */
final class Stairwell implements CoscoFeature {

    /** Where a stairwell's doorways open. */
    enum Doors {
        /** Through both end walls. */
        ENDS,
        /** Through the side wall at {@code lane − 1}, at both landings. */
        SIDE_LOW,
        /** Through the side wall at {@code lane + 2}, at both landings. */
        SIDE_HIGH,
        /**
         * Through both side walls at both landings: a stairwell standing in a row of rooms, which opens
         * onto the corridor on one side and into the room it displaced on the other.
         */
        BOTH_SIDES,
        /**
         * Through both end walls, and through both side walls at the aft landing: a stairwell that fills
         * a corridor, whose rooms either side open onto its landing.
         */
        ENDS_AND_AFT_SIDES
    }

    private final String name;
    private final int lane;
    private final int z0;
    private final int lowFloor;
    private final int highFloor;
    private final Doors doors;
    private final BlockRegion box;

    /**
     * A stairwell.
     *
     * @param name what the plan calls it
     * @param lane the lower lane's x
     * @param z0 the aft landing's forward row; the flight runs {@code z0 + 1 .. z0 + 4}
     * @param lowFloor the lowest deck's floor
     * @param highFloor the highest deck's floor
     * @param doors where the doorways open
     */
    Stairwell(String name, int lane, int z0, int lowFloor, int highFloor, Doors doors) {
        if (!CoscoSpec.isFloor(lowFloor) || !CoscoSpec.isFloor(highFloor) || highFloor < lowFloor) {
            throw new IllegalArgumentException(name + ": floors " + lowFloor + ".." + highFloor);
        }
        this.name = name;
        this.lane = lane;
        this.z0 = z0;
        this.lowFloor = lowFloor;
        this.highFloor = highFloor;
        this.doors = doors;
        this.box = BlockRegion.between(new BlockCell(lane - 1, lowFloor, z0 - 2),
                new BlockCell(lane + 2, highFloor + CoscoSpec.DECK_AIR, z0 + 7));
    }

    String name() {
        return name;
    }

    int lane() {
        return lane;
    }

    int z0() {
        return z0;
    }

    int lowFloor() {
        return lowFloor;
    }

    int highFloor() {
        return highFloor;
    }

    Doors doors() {
        return doors;
    }

    @Override
    public BlockRegion box() {
        return box;
    }

    @Override
    public Phase phase() {
        return Phase.STRUCTURE;
    }

    /**
     * The cells a player stands in at each landing's doorway, one per deck: where the stairwell meets
     * the deck.
     *
     * @return the standing cells, lowest deck first
     */
    List<BlockCell> landings() {
        List<BlockCell> cells = new ArrayList<>();
        for (int floor = lowFloor; floor <= highFloor; floor += CoscoSpec.DECK_PITCH) {
            cells.add(new BlockCell(lane, floor + 1, z0 - 1));
        }
        return cells;
    }

    /**
     * The cells just outside each doorway, where a deck's corridor must be open: the plan checks
     * these are walkable.
     *
     * @return one cell per doorway per deck
     */
    List<BlockCell> thresholds() {
        List<BlockCell> cells = new ArrayList<>();
        for (int floor = lowFloor; floor <= highFloor; floor += CoscoSpec.DECK_PITCH) {
            int y = floor + 1;
            switch (doors) {
                case ENDS -> {
                    cells.add(new BlockCell(lane, y, z0 - 3));
                    cells.add(new BlockCell(lane, y, z0 + 8));
                }
                case ENDS_AND_AFT_SIDES -> {
                    cells.add(new BlockCell(lane, y, z0 - 3));
                    cells.add(new BlockCell(lane, y, z0 + 8));
                    cells.add(new BlockCell(lane - 2, y, z0 - 1));
                    cells.add(new BlockCell(lane + 3, y, z0 - 1));
                }
                case SIDE_LOW -> {
                    cells.add(new BlockCell(lane - 2, y, z0 - 1));
                    cells.add(new BlockCell(lane - 2, y, z0 + 6));
                }
                case SIDE_HIGH -> {
                    cells.add(new BlockCell(lane + 3, y, z0 - 1));
                    cells.add(new BlockCell(lane + 3, y, z0 + 6));
                }
                case BOTH_SIDES -> {
                    cells.add(new BlockCell(lane - 2, y, z0 - 1));
                    cells.add(new BlockCell(lane - 2, y, z0 + 6));
                    cells.add(new BlockCell(lane + 3, y, z0 - 1));
                    cells.add(new BlockCell(lane + 3, y, z0 + 6));
                }
                default -> throw new IllegalStateException();
            }
        }
        return cells;
    }

    /**
     * Whether a cell is one of this stairwell's doorways, or the cell just outside one, at walking
     * height: where a zone's bulkhead crossing the doorway needs a door.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return true for a doorway or its threshold
     */
    boolean opening(int x, int y, int z) {
        int floor = CoscoSpec.floorOf(y);
        int level = CoscoSpec.levelOf(y);
        if (floor < lowFloor || floor > highFloor || level < 1 || level > 3) {
            return false;
        }
        if (x < lane - 2 || x > lane + 3 || z < z0 - 3 || z > z0 + 8) {
            return false;
        }
        if (doorway(x, z, level)) {
            return true;
        }
        for (BlockCell threshold : thresholds()) {
            if (threshold.x() == x && threshold.z() == z) {
                return true;
            }
        }
        // The second row of a side doorway's threshold.
        boolean sideRow = z == z0 || z == z0 + 5;
        return switch (doors) {
            case SIDE_LOW -> x == lane - 2 && sideRow;
            case SIDE_HIGH -> x == lane + 3 && sideRow;
            case BOTH_SIDES -> (x == lane - 2 || x == lane + 3) && sideRow;
            case ENDS_AND_AFT_SIDES -> (x == lane - 2 || x == lane + 3) && z == z0;
            case ENDS -> false;
        };
    }

    private boolean doorway(int x, int z, int level) {
        if (level < 1 || level > 3) {
            return false;
        }
        boolean landingRow = z == z0 - 1 || z == z0 || z == z0 + 5 || z == z0 + 6;
        return switch (doors) {
            case ENDS -> (z == z0 - 2 || z == z0 + 7) && (x == lane || x == lane + 1);
            case SIDE_LOW -> x == lane - 1 && landingRow;
            case SIDE_HIGH -> x == lane + 2 && landingRow;
            case BOTH_SIDES -> (x == lane - 1 || x == lane + 2) && landingRow;
            case ENDS_AND_AFT_SIDES -> (z == z0 - 2 || z == z0 + 7) && (x == lane || x == lane + 1)
                    || (x == lane - 1 || x == lane + 2) && (z == z0 - 1 || z == z0);
        };
    }

    @Override
    public void paint(SectionCanvas c) {
        if (!c.meets(box)) {
            return;
        }
        int xLo = Math.max(box.min().x(), c.minX());
        int xHi = Math.min(box.max().x(), c.maxX());
        int yLo = Math.max(box.min().y(), c.minY());
        int yHi = Math.min(box.max().y(), c.maxY());
        int zLo = Math.max(box.min().z(), c.minZ());
        int zHi = Math.min(box.max().z(), c.maxZ());
        for (int x = xLo; x <= xHi; x++) {
            for (int y = yLo; y <= yHi; y++) {
                int floor = CoscoSpec.floorOf(y);
                int level = CoscoSpec.levelOf(y);
                if (floor < lowFloor || floor > highFloor) {
                    continue;
                }
                for (int z = zLo; z <= zHi; z++) {
                    paintCell(c, x, y, z, floor, level);
                }
            }
        }
    }

    private void paintCell(SectionCanvas c, int x, int y, int z, int floor, int level) {
        boolean inLanes = (x == lane || x == lane + 1) && z >= z0 - 1 && z <= z0 + 6;
        if (!inLanes) {
            // The shaft's walls; the pressure hull may stand in for them where the well meets it.
            if (level == 0) {
                c.setInterior(x, y, z, CoscoBlocks.Block.CATWALK);
            } else if (doorway(x, z, level)) {
                c.clearInterior(x, y, z);
            } else {
                c.setInterior(x, y, z, level == 4 && (z == z0 - 2 || z == z0 + 7) ? CoscoBlocks.Block.LIGHT_STRIP
                        : CoscoBlocks.Block.WALL_PANEL);
            }
            return;
        }
        int deck = (floor - lowFloor) / CoscoSpec.DECK_PITCH;
        int climbing = deck % 2;
        int laneIndex = x - lane;
        boolean flightRow = z >= z0 + 1 && z <= z0 + 4;
        if (level == 0) {
            boolean open = flightRow && laneIndex != climbing && floor > lowFloor;
            boolean topDeckClimbLane = flightRow && laneIndex == climbing && floor == highFloor;
            if (open && !topDeckClimbLane) {
                c.clearInterior(x, y, z);
            } else {
                c.setInterior(x, y, z, CoscoBlocks.Block.CATWALK);
            }
            return;
        }
        if (floor < highFloor && flightRow && laneIndex == climbing) {
            int step = climbing == 0 ? z - z0 : z0 + 5 - z;
            if (level == step) {
                c.setInterior(x, y, z, CoscoBlocks.Block.QUARTZ_STAIRS,
                        climbing == 0 ? BlockFacing.SOUTH : BlockFacing.NORTH);
                return;
            }
            if (level < step) {
                // Under a stair: the flight's own stringer.
                c.setInterior(x, y, z, CoscoBlocks.Block.SMOOTH_QUARTZ);
                return;
            }
        }
        c.clearInterior(x, y, z);
    }
}
