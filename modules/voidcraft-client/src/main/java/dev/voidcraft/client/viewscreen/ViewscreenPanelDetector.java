package dev.voidcraft.client.viewscreen;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Finds the panel a rendered screen tile belongs to, once per shape change rather than once per frame.
 *
 * <p>ADR-0083. Issue #215's finder flood-filled a tile's whole panel every time the tile was drawn, so a
 * panel of {@code n} tiles cost {@code n²} cell lookups every frame: 441 for the Endeavour's old 7×3
 * screen, and 1,679,616 — each a block-entity and a block-state read, and six neighbour reads — for a
 * 48×27 wall. Here the first tile of a panel asked about floods it once and files the answer under every
 * tile it reached, so each other tile of that panel is one map read. The answers are kept until the
 * {@code generation} the caller passes changes: the client counts every screen tile loaded, updated,
 * rotated or removed ({@code ViewscreenBlockEntity.shapeGeneration}), which are the only events that
 * change a panel's shape or its tiles' view. Nothing here runs per tick, and nothing per frame beyond
 * the one read per drawn tile.
 *
 * <p>A flood reaches at most {@link #FLOOD_LIMIT} tiles. A connected run of screens past that is refused
 * as {@link ViewscreenPanel.Refusal#TOO_MANY_TILES} at every tile the flood reached; a tile it did not
 * reach floods on its own, once, when it is first drawn. The memory is bounded too: past
 * {@link #MAX_REMEMBERED} tiles it is forgotten and rebuilt as tiles are drawn.
 *
 * <p>Engine-free: the caller answers "is there a tile of this view and face here" and "does a screen
 * facing another way share a face with this one" from its own level ({@link Tiles}). Render thread only.
 */
public final class ViewscreenPanelDetector {

    /** The most tiles one flood visits: four panels' worth, so a too-large run is still measured. */
    public static final int FLOOD_LIMIT = 4 * ViewscreenPanel.MAX_TILES;

    /** The most tiles remembered before the memory is cleared. */
    public static final int MAX_REMEMBERED = 16 * ViewscreenPanel.MAX_TILES;

    /** What the caller's level says about one cell. */
    public interface Tiles {

        /**
         * @param cell a cell
         * @param viewKey the view the panel shows
         * @param facing the panel's face
         * @return whether a screen tile showing that view, facing that way, stands there
         */
        boolean matches(BlockCell cell, long viewKey, ViewscreenPanel.Facing facing);

        /**
         * @param cell a screen tile's cell
         * @param facing its face
         * @return whether a screen facing any other way shares one of its six faces
         */
        boolean mixedNeighbour(BlockCell cell, ViewscreenPanel.Facing facing);
    }

    /**
     * One tile's answer: the shape its connected tiles make and, when that is a panel, the tile's slot.
     *
     * @param shape the panel or the refusal
     * @param across the tile's column, counted from the panel's minimum across coordinate
     * @param vertical the tile's row, counted up from the panel's bottom
     * @param key an identity for the panel within one generation: its face, corner, size and view
     */
    public record Detection(ViewscreenPanel.Shape shape, int across, int vertical, long key) {

        public Detection {
            Objects.requireNonNull(shape, "shape");
            shape.panel().ifPresent(panel -> {
                if (across < 0 || across >= panel.width() || vertical < 0 || vertical >= panel.height()) {
                    throw new IllegalArgumentException("tile lies outside viewscreen panel");
                }
            });
        }

        /** @return the panel, when the tile's screens make one */
        public Optional<ViewscreenPanel> panel() {
            return shape.panel();
        }
    }

    private record Entry(long viewKey, ViewscreenPanel.Facing facing, Detection detection) {
    }

    private final Map<BlockCell, Entry> remembered = new HashMap<>();
    private Object world;
    private long generation = Long.MIN_VALUE;
    private long floods;
    private long cellsVisited;

    /**
     * The panel a tile belongs to.
     *
     * @param world the level the tile is in; a different one forgets everything
     * @param generation the caller's shape-change count; a different one forgets everything
     * @param origin the tile's cell
     * @param viewKey the tile's view
     * @param facing the tile's face
     * @param tiles what the level says
     * @return the tile's answer
     */
    public Detection detect(Object world, long generation, BlockCell origin, long viewKey,
            ViewscreenPanel.Facing facing, Tiles tiles) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(tiles, "tiles");
        if (world != this.world || generation != this.generation || remembered.size() > MAX_REMEMBERED) {
            remembered.clear();
            this.world = world;
            this.generation = generation;
        }
        Entry entry = remembered.get(origin);
        if (entry != null && entry.viewKey() == viewKey && entry.facing() == facing) {
            return entry.detection();
        }
        return flood(origin, viewKey, facing, tiles);
    }

    /** @return how many floods have run since this detector was made */
    public long floods() {
        return floods;
    }

    /** @return how many cells those floods examined */
    public long cellsVisited() {
        return cellsVisited;
    }

    /** @return how many tiles are remembered now */
    public int remembered() {
        return remembered.size();
    }

    /** Forgets everything, as a level change does. */
    public void clear() {
        remembered.clear();
        world = null;
        generation = Long.MIN_VALUE;
    }

    private Detection flood(BlockCell origin, long viewKey, ViewscreenPanel.Facing facing, Tiles tiles) {
        floods++;
        List<BlockCell> cells = new ArrayList<>();
        Set<BlockCell> visited = new HashSet<>();
        ArrayDeque<BlockCell> pending = new ArrayDeque<>();
        pending.add(origin);
        boolean mixed = false;
        boolean capped = false;
        while (!pending.isEmpty()) {
            BlockCell candidate = pending.removeFirst();
            if (!visited.add(candidate)) {
                continue;
            }
            cellsVisited++;
            if (!tiles.matches(candidate, viewKey, facing)) {
                continue;
            }
            // A perpendicular screen sharing an edge makes the shape invalid, not two windows that disagree
            // about the surface. The flood still runs to the end, so every tile it reached learns so.
            mixed |= tiles.mixedNeighbour(candidate, facing);
            cells.add(candidate);
            if (cells.size() >= FLOOD_LIMIT) {
                capped = true;
                break;
            }
            for (BlockCell next : planeNeighbours(candidate, facing)) {
                if (!visited.contains(next)) {
                    pending.addLast(next);
                }
            }
        }
        ViewscreenPanel.Shape shape;
        if (cells.isEmpty()) {
            shape = ViewscreenPanel.Shape.refused(ViewscreenPanel.Refusal.NO_TILES, 0, 0, 0);
        } else if (capped) {
            shape = ViewscreenPanel.Shape.refused(ViewscreenPanel.Refusal.TOO_MANY_TILES, 0, 0, cells.size());
        } else if (mixed) {
            ViewscreenPanel.Shape measured = ViewscreenPanel.shape(cells, facing);
            shape = ViewscreenPanel.Shape.refused(ViewscreenPanel.Refusal.MIXED_FACING, measured.width(),
                    measured.height(), cells.size());
        } else {
            shape = ViewscreenPanel.shape(cells, facing);
        }
        Detection answer = null;
        for (BlockCell cell : cells) {
            Detection detection = detectionOf(shape, cell, facing, viewKey);
            remembered.put(cell, new Entry(viewKey, facing, detection));
            if (cell.equals(origin)) {
                answer = detection;
            }
        }
        return answer != null ? answer : detectionOf(shape, origin, facing, viewKey);
    }

    private static Detection detectionOf(ViewscreenPanel.Shape shape, BlockCell cell, ViewscreenPanel.Facing facing,
            long viewKey) {
        if (shape.panel().isEmpty()) {
            return new Detection(shape, 0, 0, 0L);
        }
        ViewscreenPanel panel = shape.panel().orElseThrow();
        int across = facing.across(cell) - facing.across(panel.minimumCell());
        int vertical = cell.y() - panel.minimumCell().y();
        return new Detection(shape, across, vertical, keyOf(panel, viewKey));
    }

    /**
     * An identity for a panel: its face, corner, size and view, hashed to a positive number.
     *
     * @param panel the panel
     * @param viewKey its view
     * @return the key
     */
    public static long keyOf(ViewscreenPanel panel, long viewKey) {
        long hash = 0x9E3779B97F4A7C15L;
        hash = mix(hash, viewKey);
        hash = mix(hash, panel.minimumCell().x());
        hash = mix(hash, panel.minimumCell().y());
        hash = mix(hash, panel.minimumCell().z());
        hash = mix(hash, panel.facing().ordinal());
        hash = mix(hash, panel.width());
        hash = mix(hash, panel.height());
        long positive = hash & Long.MAX_VALUE;
        return positive == 0L ? 1L : positive;
    }

    private static long mix(long current, long value) {
        long mixed = current ^ (value + 0x9E3779B97F4A7C15L + (current << 6) + (current >>> 2));
        return mixed ^ mixed >>> 33;
    }

    private static BlockCell[] planeNeighbours(BlockCell cell, ViewscreenPanel.Facing facing) {
        return switch (facing) {
            case NORTH, SOUTH -> new BlockCell[] {
                new BlockCell(cell.x() + 1, cell.y(), cell.z()), new BlockCell(cell.x() - 1, cell.y(), cell.z()),
                new BlockCell(cell.x(), cell.y() + 1, cell.z()), new BlockCell(cell.x(), cell.y() - 1, cell.z())};
            case EAST, WEST -> new BlockCell[] {
                new BlockCell(cell.x(), cell.y(), cell.z() + 1), new BlockCell(cell.x(), cell.y(), cell.z() - 1),
                new BlockCell(cell.x(), cell.y() + 1, cell.z()), new BlockCell(cell.x(), cell.y() - 1, cell.z())};
        };
    }
}
