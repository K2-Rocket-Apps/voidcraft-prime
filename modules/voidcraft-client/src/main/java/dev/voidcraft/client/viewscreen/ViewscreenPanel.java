package dev.voidcraft.client.viewscreen;

import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable bounds for one solid, same-facing rectangular viewscreen panel.
 *
 * <p>This is presentation geometry only. It consumes already-synchronized placed-block cells and
 * never assigns a camera, validates a ship, or reaches into Minecraft state.
 *
 * <p>ADR-0083: a panel may be up to {@value #MAX_WIDTH} by {@value #MAX_HEIGHT} tiles — 16:9, a whole
 * bridge wall — where Issue #215 stopped at 8 by 5. The rules are unchanged: one plane, one face, no
 * hole, no tile twice. A shape that breaks one is refused with the rule it broke ({@link Shape}), so a
 * player can be told why a wall of screens shows static, never shown part of it.
 *
 * @param facing normal of every panel tile
 * @param minimumCell lowest across/vertical cell in the panel's local plane
 * @param width horizontal span, from one through {@value #MAX_WIDTH}
 * @param height vertical span, from one through {@value #MAX_HEIGHT}
 */
public record ViewscreenPanel(Facing facing, BlockCell minimumCell, int width, int height) {

    /** Maximum horizontal panel span accepted for one render target. */
    public static final int MAX_WIDTH = 48;

    /** Maximum vertical panel span accepted for one render target. */
    public static final int MAX_HEIGHT = 27;

    /** The most tiles one panel holds: {@value #MAX_WIDTH} × {@value #MAX_HEIGHT}. */
    public static final int MAX_TILES = MAX_WIDTH * MAX_HEIGHT;

    public ViewscreenPanel {
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(minimumCell, "minimumCell");
        if (width < 1 || width > MAX_WIDTH || height < 1 || height > MAX_HEIGHT) {
            throw new IllegalArgumentException("viewscreen panel dimensions are outside bounds");
        }
    }

    /** @return how many tiles the panel holds */
    public int tiles() {
        return width * height;
    }

    /** The four horizontal block normals a camera or panel can expose. */
    public enum Facing {
        NORTH,
        SOUTH,
        EAST,
        WEST;

        /** @return the cell's coordinate along the panel's normal: every tile of a panel shares it */
        public int plane(BlockCell cell) {
            return switch (this) {
                case NORTH, SOUTH -> cell.z();
                case EAST, WEST -> cell.x();
            };
        }

        /** @return the cell's coordinate across the panel, along its width */
        public int across(BlockCell cell) {
            return switch (this) {
                case NORTH, SOUTH -> cell.x();
                case EAST, WEST -> cell.z();
            };
        }

        /** @return the cell at a plane, across and height coordinate */
        public BlockCell cell(int plane, int across, int y) {
            return switch (this) {
                case NORTH, SOUTH -> new BlockCell(across, y, plane);
                case EAST, WEST -> new BlockCell(plane, y, across);
            };
        }
    }

    /** Why a set of screen tiles is not one panel. */
    public enum Refusal {
        /** Nothing to build a panel from. */
        NO_TILES,
        /** The same tile was offered twice. */
        DUPLICATE_TILE,
        /** The tiles are not all in one plane. */
        NOT_ONE_PLANE,
        /** Wider than {@value ViewscreenPanel#MAX_WIDTH} tiles. */
        TOO_WIDE,
        /** Taller than {@value ViewscreenPanel#MAX_HEIGHT} tiles. */
        TOO_TALL,
        /** Within its bounds the rectangle is not full: a hole or a missing corner. */
        NOT_SOLID,
        /** A screen facing another way shares a face with one of its tiles. */
        MIXED_FACING,
        /** More connected tiles than any legal panel could hold; detection stopped counting. */
        TOO_MANY_TILES;

        /** @return the translation key that states the refusal to a player */
        public String key() {
            return "voidcraft.viewscreen.panel." + name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * What a set of tiles makes: a panel, or the rule it broke and the size it was.
     *
     * @param panel the panel, when the tiles form one
     * @param refusal the rule broken, when they do not
     * @param width the tiles' span across, as far as it was measured
     * @param height the tiles' span up
     * @param tiles how many tiles there were, as far as they were counted
     */
    public record Shape(Optional<ViewscreenPanel> panel, Optional<Refusal> refusal, int width, int height,
            int tiles) {

        public Shape {
            Objects.requireNonNull(panel, "panel");
            Objects.requireNonNull(refusal, "refusal");
            if (panel.isPresent() == refusal.isPresent()) {
                throw new IllegalArgumentException("a shape is either a panel or a refusal");
            }
        }

        /** @return a formed panel's shape */
        public static Shape formed(ViewscreenPanel panel) {
            return new Shape(Optional.of(panel), Optional.empty(), panel.width(), panel.height(), panel.tiles());
        }

        /** @return a refused shape */
        public static Shape refused(Refusal refusal, int width, int height, int tiles) {
            return new Shape(Optional.empty(), Optional.of(refusal), width, height, tiles);
        }

        /** @return whether the tiles make a panel */
        public boolean formed() {
            return panel.isPresent();
        }

        /**
         * The refusal as a player reads it: the rule, the size found and the limit, in one line.
         *
         * @return the text, empty for a formed panel
         */
        public Optional<ConsoleText> reason() {
            return refusal.map(rule -> ConsoleText.of(rule.key(), width, height, MAX_WIDTH, MAX_HEIGHT, tiles,
                    MAX_TILES));
        }

        /** @return the refusal in plain English, for logs and test messages */
        public String describe() {
            if (panel.isPresent()) {
                return "a " + width + "×" + height + " panel";
            }
            return switch (refusal.orElseThrow()) {
                case NO_TILES -> "refused: no tiles";
                case DUPLICATE_TILE -> "refused: a tile offered twice";
                case NOT_ONE_PLANE -> "refused: tiles in more than one plane";
                case TOO_WIDE -> "refused: " + width + " tiles wide, the most is " + MAX_WIDTH;
                case TOO_TALL -> "refused: " + height + " tiles tall, the most is " + MAX_HEIGHT;
                case NOT_SOLID -> "refused: a " + width + "×" + height + " rectangle with " + (width * height - tiles)
                        + " tiles missing";
                case MIXED_FACING -> "refused: a screen facing another way touches it";
                case TOO_MANY_TILES -> "refused: more than " + tiles + " connected tiles";
            };
        }
    }

    /**
     * Builds panel bounds only when the cells fill a solid in-range rectangle in one plane.
     *
     * @param cells placed screen cells with the same already-validated facing
     * @param facing shared horizontal facing
     * @return rectangle bounds, or empty for a hole, duplicate, plane mismatch, or oversized span
     */
    public static Optional<ViewscreenPanel> of(Collection<BlockCell> cells, Facing facing) {
        return shape(cells, facing).panel();
    }

    /**
     * What the cells make, and when they make no panel, why not.
     *
     * @param cells placed screen cells with the same already-validated facing
     * @param facing shared horizontal facing
     * @return the panel, or the rule the cells broke
     */
    public static Shape shape(Collection<BlockCell> cells, Facing facing) {
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(facing, "facing");
        if (cells.isEmpty()) {
            return Shape.refused(Refusal.NO_TILES, 0, 0, 0);
        }
        Set<BlockCell> unique = new LinkedHashSet<>();
        for (BlockCell cell : cells) {
            if (!unique.add(Objects.requireNonNull(cell, "cell"))) {
                return Shape.refused(Refusal.DUPLICATE_TILE, 0, 0, cells.size());
            }
        }
        BlockCell first = unique.iterator().next();
        int plane = facing.plane(first);
        int minimumAcross = Integer.MAX_VALUE;
        int maximumAcross = Integer.MIN_VALUE;
        int minimumY = Integer.MAX_VALUE;
        int maximumY = Integer.MIN_VALUE;
        boolean onePlane = true;
        for (BlockCell cell : unique) {
            onePlane &= facing.plane(cell) == plane;
            int across = facing.across(cell);
            minimumAcross = Math.min(minimumAcross, across);
            maximumAcross = Math.max(maximumAcross, across);
            minimumY = Math.min(minimumY, cell.y());
            maximumY = Math.max(maximumY, cell.y());
        }
        int width = maximumAcross - minimumAcross + 1;
        int height = maximumY - minimumY + 1;
        if (!onePlane) {
            return Shape.refused(Refusal.NOT_ONE_PLANE, width, height, unique.size());
        }
        if (width > MAX_WIDTH) {
            return Shape.refused(Refusal.TOO_WIDE, width, height, unique.size());
        }
        if (height > MAX_HEIGHT) {
            return Shape.refused(Refusal.TOO_TALL, width, height, unique.size());
        }
        if (unique.size() != width * height) {
            return Shape.refused(Refusal.NOT_SOLID, width, height, unique.size());
        }
        for (int y = minimumY; y <= maximumY; y++) {
            for (int across = minimumAcross; across <= maximumAcross; across++) {
                if (!unique.contains(facing.cell(plane, across, y))) {
                    return Shape.refused(Refusal.NOT_SOLID, width, height, unique.size());
                }
            }
        }
        return Shape.formed(new ViewscreenPanel(
                facing, facing.cell(plane, minimumAcross, minimumY), width, height));
    }
}
