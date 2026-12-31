package dev.voidcraft.model.farhull;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Objects;

/**
 * The blocks of a hull an eye outside her could see, block for block (ADR-0182 Amendment 2): her exterior shell, and
 * through glass and other see-through blocks one block deep, as block states, by ship-local section. No interior, no
 * block-entity data, no names: only what each block is and how it stands.
 *
 * @param bounds the ship-local extent she was read in
 * @param palette every distinct block of the shell once; index {@code i} of the palette is cell value {@code i + 1}
 * @param sections every section of the extent that holds at least one shell block, in reading order
 * @param blocks how many blocks the shell holds
 */
public record HullBlockShell(BlockRegion bounds, List<BlockSection.Entry> palette, List<Section> sections,
        int blocks) {

    public HullBlockShell {
        Objects.requireNonNull(bounds, "bounds");
        palette = List.copyOf(palette);
        sections = List.copyOf(sections);
        if (blocks < 0) {
            throw new IllegalArgumentException("a shell holds no fewer than no blocks");
        }
        for (BlockSection.Entry entry : palette) {
            if (entry.isAir()) {
                throw new IllegalArgumentException("air is no block of a shell");
            }
        }
    }

    /**
     * One section of the shell.
     *
     * @param min its lowest cell, every coordinate a multiple of {@value BlockSection#EDGE}
     * @param cells one value a cell, in {@link BlockSection#index} order: 0 for nothing sent, else the palette
     *     index plus 1
     * @param blocks how many of its cells hold a shell block
     */
    public record Section(BlockCell min, short[] cells, int blocks) {

        public Section {
            Objects.requireNonNull(min, "min");
            Objects.requireNonNull(cells, "cells");
            if (cells.length != BlockSection.CELLS) {
                throw new IllegalArgumentException("a section holds " + BlockSection.CELLS + " cells");
            }
            if (Math.floorMod(min.x(), BlockSection.EDGE) != 0 || Math.floorMod(min.y(), BlockSection.EDGE) != 0
                    || Math.floorMod(min.z(), BlockSection.EDGE) != 0) {
                throw new IllegalArgumentException("a section starts on a multiple of " + BlockSection.EDGE);
            }
            cells = cells.clone();
        }

        /**
         * @param dx x within the section
         * @param dy y within the section
         * @param dz z within the section
         * @return 0 for nothing sent, else the palette index plus 1
         */
        public int at(int dx, int dy, int dz) {
            return cells[BlockSection.index(dx, dy, dz)];
        }

        /** @return a copy of the cells */
        @Override
        public short[] cells() {
            return cells.clone();
        }
    }

    /**
     * @param x a ship-local block
     * @param y a ship-local block
     * @param z a ship-local block
     * @return what the shell holds there, or empty when nothing was kept there
     */
    public java.util.Optional<BlockSection.Entry> at(int x, int y, int z) {
        BlockCell min = BlockSection.sectionMinOf(new BlockCell(x, y, z));
        for (Section section : sections) {
            if (section.min().equals(min)) {
                int value = section.at(x - min.x(), y - min.y(), z - min.z());
                return value == 0 ? java.util.Optional.empty() : java.util.Optional.of(palette.get(value - 1));
            }
        }
        return java.util.Optional.empty();
    }
}
