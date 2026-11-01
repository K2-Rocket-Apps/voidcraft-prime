package dev.voidcraft.contract.appearance;

import java.util.Arrays;
import java.util.Objects;

/**
 * The appearances one chunk column holds, or the part of them that changed, as the server tells a client.
 *
 * <p>Blocks are named by the registry's network ids, the same numbers vanilla's own chunk packets use: an entry's
 * original block (which the client checks against the block it actually holds, so a stale entry can never restyle
 * a different block) and the block state to draw in its place. The palette keeps a chunk of identical restyles to
 * one pair of ids.
 *
 * @param chunkX the chunk column's x
 * @param chunkZ the chunk column's z
 * @param replace whether this payload replaces everything the client holds for the column (the first of a full
 *     snapshot) rather than changing only the cells it lists
 * @param originals the palette's original block network ids
 * @param appearances the palette's appearance block-state network ids, one per original
 * @param cells the cells' {@link dev.voidcraft.model.appearance.ChunkCellKey} keys
 * @param paletteRefs for each cell, its palette index plus one, or 0 when the cell is restored
 */
public record AppearanceChunkPayload(int chunkX, int chunkZ, boolean replace, int[] originals, int[] appearances,
        int[] cells, int[] paletteRefs) {

    /** The most palette entries one payload carries. */
    public static final int MAX_PALETTE = 4_096;

    /** The most cells one payload carries; a fuller chunk is sent as several. */
    public static final int MAX_CELLS = 16_384;

    public AppearanceChunkPayload {
        Objects.requireNonNull(originals, "originals");
        Objects.requireNonNull(appearances, "appearances");
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(paletteRefs, "paletteRefs");
        if (originals.length != appearances.length || originals.length > MAX_PALETTE) {
            throw new IllegalArgumentException("palette must pair originals and appearances, at most " + MAX_PALETTE);
        }
        if (cells.length != paletteRefs.length || cells.length > MAX_CELLS) {
            throw new IllegalArgumentException("cells must pair keys and references, at most " + MAX_CELLS);
        }
        for (int ref : paletteRefs) {
            if (ref < 0 || ref > originals.length) {
                throw new IllegalArgumentException("palette reference " + ref + " is out of range");
            }
        }
        originals = originals.clone();
        appearances = appearances.clone();
        cells = cells.clone();
        paletteRefs = paletteRefs.clone();
    }

    @Override
    public int[] originals() {
        return originals.clone();
    }

    @Override
    public int[] appearances() {
        return appearances.clone();
    }

    @Override
    public int[] cells() {
        return cells.clone();
    }

    @Override
    public int[] paletteRefs() {
        return paletteRefs.clone();
    }

    /** @return how many cells the payload lists */
    public int size() {
        return cells.length;
    }

    /**
     * @param index a cell's position in this payload
     * @return its key
     */
    public int cell(int index) {
        return cells[index];
    }

    /**
     * @param index a cell's position in this payload
     * @return its palette index plus one, or 0 when the cell is restored
     */
    public int paletteRef(int index) {
        return paletteRefs[index];
    }

    /**
     * @param paletteIndex a palette index
     * @return that entry's original block network id
     */
    public int original(int paletteIndex) {
        return originals[paletteIndex];
    }

    /**
     * @param paletteIndex a palette index
     * @return that entry's appearance block-state network id
     */
    public int appearance(int paletteIndex) {
        return appearances[paletteIndex];
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AppearanceChunkPayload that
                && chunkX == that.chunkX && chunkZ == that.chunkZ && replace == that.replace
                && Arrays.equals(originals, that.originals) && Arrays.equals(appearances, that.appearances)
                && Arrays.equals(cells, that.cells) && Arrays.equals(paletteRefs, that.paletteRefs);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hash(chunkX, chunkZ, replace);
        hash = 31 * hash + Arrays.hashCode(originals);
        hash = 31 * hash + Arrays.hashCode(appearances);
        hash = 31 * hash + Arrays.hashCode(cells);
        return 31 * hash + Arrays.hashCode(paletteRefs);
    }

    @Override
    public String toString() {
        return "AppearanceChunkPayload[chunk=" + chunkX + "," + chunkZ + ", replace=" + replace
                + ", palette=" + originals.length + ", cells=" + cells.length + "]";
    }
}
