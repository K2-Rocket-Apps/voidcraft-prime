package dev.voidcraft.model.atmosphere;

import java.util.Objects;

/**
 * Immutable cell states of one region: the compact mirror of authored blocks that topology reads.
 *
 * <p>One byte per cell — substance ordinal plus a bulkhead bit — so a stored region costs 512
 * bytes however it is shaped, and a snapshot is a shallow map copy over shared instances rather
 * than a grid walk. Cells are {@link CellState#AIR} by default; a region every cell of which is
 * air is not stored at all, which is what makes unstored space mean vacuum.
 */
public final class RegionState {

    private static final RegionState ALL_AIR = new RegionState(new byte[RegionKey.CELLS], 0);
    private static final CellSubstance[] SUBSTANCES = CellSubstance.values();
    private static final int BULKHEAD_BIT = 8;

    private final byte[] cells;
    private final int nonAir;

    private RegionState(byte[] cells, int nonAir) {
        this.cells = cells;
        this.nonAir = nonAir;
    }

    /** The shared region every cell of which is air. */
    public static RegionState allAir() {
        return ALL_AIR;
    }

    /**
     * The state of one cell.
     *
     * @param index the packed cell index, 0..511
     * @return the cell's state
     */
    public CellState stateAt(int index) {
        byte packed = cells[checkIndex(index)];
        if (packed == 0) {
            return CellState.AIR;
        }
        return new CellState(
                SUBSTANCES[packed & (BULKHEAD_BIT - 1)], (packed & BULKHEAD_BIT) != 0);
    }

    /**
     * The substance of one cell, without allocating a state.
     *
     * @param index the packed cell index, 0..511
     * @return the cell's substance
     */
    public CellSubstance substanceAt(int index) {
        return SUBSTANCES[cells[checkIndex(index)] & (BULKHEAD_BIT - 1)];
    }

    /**
     * This region with one cell changed.
     *
     * @param index the packed cell index, 0..511
     * @param state the new state
     * @return a new region, or this one when nothing changes
     */
    public RegionState with(int index, CellState state) {
        Objects.requireNonNull(state, "state");
        byte packed = pack(state);
        if (cells[checkIndex(index)] == packed) {
            return this;
        }
        byte[] copy = cells.clone();
        int count = nonAir;
        if (copy[index] != 0) {
            count--;
        }
        copy[index] = packed;
        if (packed != 0) {
            count++;
        }
        if (count == 0) {
            return ALL_AIR;
        }
        return new RegionState(copy, count);
    }

    /** How many cells are not air. */
    public int nonAirCount() {
        return nonAir;
    }

    /** Whether every cell is air. */
    public boolean empty() {
        return nonAir == 0;
    }

    private static byte pack(CellState state) {
        int packed = state.substance().ordinal();
        if (state.bulkhead()) {
            packed |= BULKHEAD_BIT;
        }
        return (byte) packed;
    }

    private static int checkIndex(int index) {
        if (index < 0 || index >= RegionKey.CELLS) {
            throw new IllegalArgumentException("cell index out of range: " + index);
        }
        return index;
    }
}
