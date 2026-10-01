package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlock;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.client.viewscreen.ViewscreenPanelDetector;
import dev.voidcraft.model.space.BlockCell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Finds the bounded, solid panel around a tile that is already being rendered.
 *
 * <p>It examines only directly connected viewscreen tiles in the same block plane, with the same view
 * (ADR-0078: {@code ViewscreenBlockEntity.viewKey}, derived from the synchronized view and camera cell,
 * never a component key) and face. It never loads a chunk: {@link Level#getBlockEntity} answers only for
 * client cells that are already present. An oversized or holed panel is refused, with the rule it broke,
 * rather than being silently cropped into a plausible but incorrect camera display.
 *
 * <p>ADR-0083: the flood runs once per panel per shape change ({@link ViewscreenPanelDetector}); every
 * other tile of the panel, and every later frame, is answered from memory until a client screen tile is
 * loaded, updated, rotated or removed ({@link ViewscreenBlockEntity#shapeGeneration}).
 */
final class ViewscreenPanelFinder {

    private static final ViewscreenPanelDetector DETECTOR = new ViewscreenPanelDetector();

    private ViewscreenPanelFinder() {
    }

    /**
     * @param level current client level
     * @param origin rendered tile position
     * @param viewKey the rendered tile's view key
     * @param facing screen face
     * @return the tile's detection: its panel and slot, or the rule its tiles broke
     */
    static ViewscreenPanelDetector.Detection detect(Level level, BlockPos origin, long viewKey, Direction facing) {
        if (level == null || viewKey <= 0L || !facing.getAxis().isHorizontal()) {
            return new ViewscreenPanelDetector.Detection(
                    ViewscreenPanel.Shape.refused(ViewscreenPanel.Refusal.NO_TILES, 0, 0, 0), 0, 0, 0L);
        }
        return DETECTOR.detect(level, ViewscreenBlockEntity.shapeGeneration(), cell(origin), viewKey,
                facingOf(facing), new LevelTiles(level));
    }

    /** @return the detector, for the capture harness's counters */
    static ViewscreenPanelDetector detector() {
        return DETECTOR;
    }

    /** Forgets every panel, when the client leaves a level. */
    static void clear() {
        DETECTOR.clear();
    }

    /** The client level's answers, one block read at a time. */
    private record LevelTiles(Level level) implements ViewscreenPanelDetector.Tiles {

        @Override
        public boolean matches(BlockCell cell, long viewKey, ViewscreenPanel.Facing facing) {
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            if (!(level.getBlockEntity(pos) instanceof ViewscreenBlockEntity screen) || screen.viewKey() != viewKey) {
                return false;
            }
            BlockState state = level.getBlockState(pos);
            return state.getBlock() instanceof ViewscreenBlock
                    && state.getValue(ViewscreenBlock.FACING) == direction(facing);
        }

        @Override
        public boolean mixedNeighbour(BlockCell cell, ViewscreenPanel.Facing facing) {
            // This deliberately considers all six shared faces, not only the current tile's plane.
            // Otherwise NORTH notices an EAST tile on its east edge while that EAST tile looks only
            // north/south/up/down and incorrectly accepts itself as a one-cell panel.
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            for (Direction direction : Direction.values()) {
                BlockState state = level.getBlockState(pos.relative(direction));
                if (state.getBlock() instanceof ViewscreenBlock
                        && mixedFacing(direction(facing), state.getValue(ViewscreenBlock.FACING))) {
                    return true;
                }
            }
            return false;
        }
    }

    /** A shared physical face is mixed regardless of which of its two tiles begins the search. */
    static boolean mixedFacing(Direction first, Direction second) {
        return first != second;
    }

    static ViewscreenPanel.Facing facingOf(Direction facing) {
        return switch (facing) {
            case NORTH -> ViewscreenPanel.Facing.NORTH;
            case SOUTH -> ViewscreenPanel.Facing.SOUTH;
            case EAST -> ViewscreenPanel.Facing.EAST;
            case WEST -> ViewscreenPanel.Facing.WEST;
            case UP, DOWN -> throw new IllegalArgumentException("viewscreen faces must be horizontal");
        };
    }

    static Direction direction(ViewscreenPanel.Facing facing) {
        return switch (facing) {
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case EAST -> Direction.EAST;
            case WEST -> Direction.WEST;
        };
    }

    private static BlockCell cell(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * One tile's validated panel and integer slot inside its texture.
     *
     * @param panel the panel
     * @param across the tile's column from the panel's minimum across coordinate
     * @param vertical the tile's row up from the panel's bottom
     */
    record PanelTile(ViewscreenPanel panel, int across, int vertical) {

        PanelTile {
            if (across < 0 || across >= panel.width() || vertical < 0 || vertical >= panel.height()) {
                throw new IllegalArgumentException("tile lies outside viewscreen panel");
            }
        }

        /** @return a formed detection's tile, or null for a refusal */
        static PanelTile of(ViewscreenPanelDetector.Detection detection) {
            return detection.panel()
                    .map(panel -> new PanelTile(panel, detection.across(), detection.vertical()))
                    .orElse(null);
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
