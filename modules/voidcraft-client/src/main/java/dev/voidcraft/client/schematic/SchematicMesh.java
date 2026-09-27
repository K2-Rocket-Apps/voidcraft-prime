package dev.voidcraft.client.schematic;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The outer skin of a ship's blocks, for the whole-ship systems display's 3D schematic.
 *
 * <p>Only faces with no block on their far side are kept: a solid hull shows its skin and its
 * interior surfaces — the walls of its rooms — and none of the faces buried between two plates. That
 * is what lets the display draw the hull translucent, as a lit schematic with the rooms and the
 * systems inside visible through it, rather than as a solid block, while the face count grows with
 * the hull's surface and not its volume.
 */
public final class SchematicMesh {

    private SchematicMesh() {
    }

    /**
     * One visible face of one block.
     *
     * @param cell the block, ship-local
     * @param side which of its faces
     */
    public record Face(BlockCell cell, BlockFacing side) {

        public Face {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(side, "side");
        }

        /** @return the face's four corners, ship-local, going round it */
        public double[][] corners() {
            double x = cell.x();
            double y = cell.y();
            double z = cell.z();
            return switch (side) {
                case UP -> new double[][] {
                    {x, y + 1, z}, {x + 1, y + 1, z}, {x + 1, y + 1, z + 1}, {x, y + 1, z + 1}};
                case DOWN -> new double[][] {{x, y, z}, {x, y, z + 1}, {x + 1, y, z + 1}, {x + 1, y, z}};
                case NORTH -> new double[][] {{x, y, z}, {x + 1, y, z}, {x + 1, y + 1, z}, {x, y + 1, z}};
                case SOUTH -> new double[][] {
                    {x, y, z + 1}, {x, y + 1, z + 1}, {x + 1, y + 1, z + 1}, {x + 1, y, z + 1}};
                case WEST -> new double[][] {{x, y, z}, {x, y + 1, z}, {x, y + 1, z + 1}, {x, y, z + 1}};
                case EAST -> new double[][] {
                    {x + 1, y, z}, {x + 1, y, z + 1}, {x + 1, y + 1, z + 1}, {x + 1, y + 1, z}};
            };
        }
    }

    /**
     * The faces of a set of occupied cells that are not against another occupied cell.
     *
     * @param occupied the ship's block cells
     * @return every exposed face, in no particular order
     */
    public static List<Face> exposedFaces(Set<BlockCell> occupied) {
        Objects.requireNonNull(occupied, "occupied");
        List<Face> faces = new ArrayList<>();
        for (BlockCell cell : occupied) {
            for (BlockFacing side : BlockFacing.values()) {
                BlockCell beyond = new BlockCell(
                        cell.x() + side.stepX(), cell.y() + side.stepY(), cell.z() + side.stepZ());
                if (!occupied.contains(beyond)) {
                    faces.add(new Face(cell, side));
                }
            }
        }
        return faces;
    }
}
