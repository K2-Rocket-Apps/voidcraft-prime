package dev.voidcraft.model.damage;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Bounded Amanatides–Woo walk through ship-local block cells.
 *
 * <p>The origin's containing cell is always the first visit. A zero direction visits only that
 * cell. Equal-axis crossings advance X, then Y, then Z, so an edge or corner has one documented
 * order rather than an iteration-dependent one. The walk never samples a block; it only names
 * cells. A caller that needs occupancy asks {@code ShipBlockPort} for those cells, never the
 * whole ship.
 *
 * <p>Cell membership uses {@link ModelPoint#containingCell()}'s floor rule. A point exactly on a
 * positive face belongs to the higher-index cell.
 */
public final class GridTraversal {

    private GridTraversal() {
    }

    /**
     * Walk at most {@code maxCells} cells along a model-space ray.
     *
     * @param origin the start, in model metres
     * @param direction the walk direction; zero visits only the origin cell
     * @param maxCells the hard visit cap, at least one
     * @return the visited cells, length between 1 and {@code maxCells}
     */
    public static List<BlockCell> walk(ModelPoint origin, ModelVector direction, int maxCells) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(direction, "direction");
        if (maxCells < 1) {
            throw new IllegalArgumentException("max cells must be at least 1, got " + maxCells);
        }
        BlockCell start = origin.containingCell();
        if (direction.length() == 0.0) {
            return List.of(start);
        }
        double length = direction.length();
        double dx = direction.x() / length;
        double dy = direction.y() / length;
        double dz = direction.z() / length;
        int x = start.x();
        int y = start.y();
        int z = start.z();
        int stepX = stepOf(dx);
        int stepY = stepOf(dy);
        int stepZ = stepOf(dz);
        double tMaxX = boundaryT(origin.x(), dx, x, stepX);
        double tMaxY = boundaryT(origin.y(), dy, y, stepY);
        double tMaxZ = boundaryT(origin.z(), dz, z, stepZ);
        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : 1.0 / Math.abs(dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : 1.0 / Math.abs(dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : 1.0 / Math.abs(dz);
        List<BlockCell> cells = new ArrayList<>(maxCells);
        for (int i = 0; i < maxCells; i++) {
            cells.add(new BlockCell(x, y, z));
            if (stepX == 0 && stepY == 0 && stepZ == 0) {
                break;
            }
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                if (stepX == 0) {
                    break;
                }
                x = addIndex(x, stepX);
                tMaxX += tDeltaX;
            } else if (tMaxY <= tMaxZ) {
                if (stepY == 0) {
                    break;
                }
                y = addIndex(y, stepY);
                tMaxY += tDeltaY;
            } else {
                if (stepZ == 0) {
                    break;
                }
                z = addIndex(z, stepZ);
                tMaxZ += tDeltaZ;
            }
        }
        return List.copyOf(cells);
    }

    private static int stepOf(double component) {
        if (component > 0.0) {
            return 1;
        }
        if (component < 0.0) {
            return -1;
        }
        return 0;
    }

    private static double boundaryT(double position, double direction, int cell, int step) {
        if (step == 0) {
            return Double.POSITIVE_INFINITY;
        }
        double boundary = step > 0 ? cell + 1.0 : cell;
        return (boundary - position) / direction;
    }

    private static int addIndex(int cell, int step) {
        try {
            return Math.addExact(cell, step);
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("grid walk left block index range at " + cell, overflow);
        }
    }
}
