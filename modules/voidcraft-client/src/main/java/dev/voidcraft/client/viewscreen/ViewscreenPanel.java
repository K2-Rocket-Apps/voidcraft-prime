package dev.voidcraft.client.viewscreen;

import dev.voidcraft.model.space.BlockCell;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable bounds for one solid, same-facing rectangular viewscreen panel.
 *
 * <p>This is presentation geometry only. It consumes already-synchronized placed-block cells and
 * never assigns a camera, validates a ship, or reaches into Minecraft state.
 *
 * @param facing normal of every panel tile
 * @param minimumCell lowest across/vertical cell in the panel's local plane
 * @param width horizontal span, from one through {@value #MAX_WIDTH}
 * @param height vertical span, from one through {@value #MAX_HEIGHT}
 */
public record ViewscreenPanel(Facing facing, BlockCell minimumCell, int width, int height) {

    /** Maximum horizontal panel span accepted for one render target. */
    public static final int MAX_WIDTH = 8;

    /** Maximum vertical panel span accepted for one render target. */
    public static final int MAX_HEIGHT = 5;

    public ViewscreenPanel {
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(minimumCell, "minimumCell");
        if (width < 1 || width > MAX_WIDTH || height < 1 || height > MAX_HEIGHT) {
            throw new IllegalArgumentException("viewscreen panel dimensions are outside bounds");
        }
    }

    /** The four horizontal block normals a camera or panel can expose. */
    public enum Facing {
        NORTH,
        SOUTH,
        EAST,
        WEST;

        private int plane(BlockCell cell) {
            return switch (this) {
                case NORTH, SOUTH -> cell.z();
                case EAST, WEST -> cell.x();
            };
        }

        private int across(BlockCell cell) {
            return switch (this) {
                case NORTH, SOUTH -> cell.x();
                case EAST, WEST -> cell.z();
            };
        }

        private BlockCell cell(int plane, int across, int y) {
            return switch (this) {
                case NORTH, SOUTH -> new BlockCell(across, y, plane);
                case EAST, WEST -> new BlockCell(plane, y, across);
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
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(facing, "facing");
        if (cells.isEmpty()) {
            return Optional.empty();
        }
        Set<BlockCell> unique = new LinkedHashSet<>();
        for (BlockCell cell : cells) {
            if (!unique.add(Objects.requireNonNull(cell, "cell"))) {
                return Optional.empty();
            }
        }
        BlockCell first = unique.iterator().next();
        int plane = facing.plane(first);
        int minimumAcross = Integer.MAX_VALUE;
        int maximumAcross = Integer.MIN_VALUE;
        int minimumY = Integer.MAX_VALUE;
        int maximumY = Integer.MIN_VALUE;
        for (BlockCell cell : unique) {
            if (facing.plane(cell) != plane) {
                return Optional.empty();
            }
            int across = facing.across(cell);
            minimumAcross = Math.min(minimumAcross, across);
            maximumAcross = Math.max(maximumAcross, across);
            minimumY = Math.min(minimumY, cell.y());
            maximumY = Math.max(maximumY, cell.y());
        }
        int width = maximumAcross - minimumAcross + 1;
        int height = maximumY - minimumY + 1;
        if (width > MAX_WIDTH || height > MAX_HEIGHT || unique.size() != width * height) {
            return Optional.empty();
        }
        for (int y = minimumY; y <= maximumY; y++) {
            for (int across = minimumAcross; across <= maximumAcross; across++) {
                if (!unique.contains(facing.cell(plane, across, y))) {
                    return Optional.empty();
                }
            }
        }
        return Optional.of(new ViewscreenPanel(
                facing, facing.cell(plane, minimumAcross, minimumY), width, height));
    }
}
