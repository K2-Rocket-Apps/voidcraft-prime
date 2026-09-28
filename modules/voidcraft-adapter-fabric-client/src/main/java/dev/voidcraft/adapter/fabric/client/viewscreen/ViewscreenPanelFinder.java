package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlock;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Finds one bounded, solid panel around a tile that is already being rendered.
 *
 * <p>This examines only directly connected viewscreen tiles in the same block plane, with the
 * same view (ADR-0078: {@code ViewscreenBlockEntity.viewKey}, derived from the synchronized view and
 * camera cell, never a component key) and face. It never loads a chunk: {@link Level#getBlockEntity}
 * answers only for client cells that are already present. The search stops at forty-one cells, so
 * an oversized connected panel is rejected rather than being silently cropped into a plausible
 * but incorrect camera display.
 */
final class ViewscreenPanelFinder {

    private static final int MAX_CELLS = ViewscreenPanel.MAX_WIDTH * ViewscreenPanel.MAX_HEIGHT;

    private ViewscreenPanelFinder() {
    }

    /**
     * @param level current client level
     * @param origin rendered tile position
     * @param viewKey the rendered tile's view key
     * @param facing screen face
     * @return a panel and this tile's texture coordinate, or empty when the linked tiles are not
     *     one legal rectangle
     */
    static Optional<PanelTile> find(
            Level level, BlockPos origin, long viewKey, Direction facing) {
        if (level == null || viewKey <= 0L || !facing.getAxis().isHorizontal()) {
            return Optional.empty();
        }
        ViewscreenPanel.Facing panelFacing = facingOf(facing);
        Set<BlockCell> cells = connectedCells(level, origin, viewKey, facing);
        if (cells.isEmpty() || cells.size() > MAX_CELLS) {
            return Optional.empty();
        }
        return ViewscreenPanel.of(cells, panelFacing).map(panel -> {
            BlockCell originCell = cell(origin);
            int across = across(panelFacing, originCell) - across(panelFacing, panel.minimumCell());
            int vertical = originCell.y() - panel.minimumCell().y();
            return new PanelTile(panel, across, vertical);
        });
    }

    private static Set<BlockCell> connectedCells(
            Level level, BlockPos origin, long viewKey, Direction facing) {
        Set<BlockCell> cells = new LinkedHashSet<>();
        ArrayDeque<BlockPos> pending = new ArrayDeque<>();
        Set<BlockPos> visited = new LinkedHashSet<>();
        pending.add(origin);
        while (!pending.isEmpty()) {
            BlockPos candidate = pending.removeFirst();
            if (!visited.add(candidate) || !matches(level, candidate, viewKey, facing)) {
                continue;
            }
            if (hasMixedFacingNeighbour(level, candidate, facing)) {
                // A perpendicular screen sharing this rectangle's edge is an invalid panel shape,
                // not an excuse to render two one-tile windows that disagree about the surface.
                return Set.of();
            }
            cells.add(cell(candidate));
            if (cells.size() > MAX_CELLS) {
                return cells;
            }
            for (Direction direction : planeNeighbours(facing)) {
                pending.addLast(candidate.relative(direction));
            }
        }
        return cells;
    }

    private static boolean matches(Level level, BlockPos pos, long viewKey, Direction facing) {
        if (!(level.getBlockEntity(pos) instanceof ViewscreenBlockEntity screen)
                || screen.viewKey() != viewKey) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof ViewscreenBlock
                && state.getValue(ViewscreenBlock.FACING) == facing;
    }

    private static boolean hasMixedFacingNeighbour(Level level, BlockPos pos, Direction facing) {
        // This deliberately considers all six shared faces, not only the current tile's plane.
        // Otherwise NORTH notices an EAST tile on its east edge while that EAST tile looks only
        // north/south/up/down and incorrectly accepts itself as a one-cell panel.
        for (Direction direction : Direction.values()) {
            BlockState state = level.getBlockState(pos.relative(direction));
            if (state.getBlock() instanceof ViewscreenBlock
                    && mixedFacing(facing, state.getValue(ViewscreenBlock.FACING))) {
                return true;
            }
        }
        return false;
    }

    /** A shared physical face is mixed regardless of which of its two tiles begins the search. */
    static boolean mixedFacing(Direction first, Direction second) {
        return first != second;
    }

    private static Direction[] planeNeighbours(Direction facing) {
        return switch (facing.getAxis()) {
            case X -> new Direction[] {Direction.NORTH, Direction.SOUTH, Direction.UP, Direction.DOWN};
            case Z -> new Direction[] {Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN};
            case Y -> throw new IllegalArgumentException("viewscreen faces must be horizontal");
        };
    }

    private static ViewscreenPanel.Facing facingOf(Direction facing) {
        return switch (facing) {
            case NORTH -> ViewscreenPanel.Facing.NORTH;
            case SOUTH -> ViewscreenPanel.Facing.SOUTH;
            case EAST -> ViewscreenPanel.Facing.EAST;
            case WEST -> ViewscreenPanel.Facing.WEST;
            case UP, DOWN -> throw new IllegalArgumentException("viewscreen faces must be horizontal");
        };
    }

    private static int across(ViewscreenPanel.Facing facing, BlockCell cell) {
        return switch (facing) {
            case NORTH, SOUTH -> cell.x();
            case EAST, WEST -> cell.z();
        };
    }

    private static BlockCell cell(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    /** One tile's validated panel and integer slot inside its texture. */
    record PanelTile(ViewscreenPanel panel, int across, int vertical) {

        PanelTile {
            if (across < 0 || across >= panel.width() || vertical < 0 || vertical >= panel.height()) {
                throw new IllegalArgumentException("tile lies outside viewscreen panel");
            }
        }

        float u0() {
            return textureAcross() / (float) panel.width();
        }

        float u1() {
            return (textureAcross() + 1) / (float) panel.width();
        }

        float v0() {
            return vertical / (float) panel.height();
        }

        float v1() {
            return (vertical + 1) / (float) panel.height();
        }

        private int textureAcross() {
            // North and east faces emit their front vertices in the inverse local across order,
            // so their panel index is flipped before becoming U. South and west already agree.
            return switch (panel.facing()) {
                case NORTH, EAST -> panel.width() - across - 1;
                case SOUTH, WEST -> across;
            };
        }
    }
}
