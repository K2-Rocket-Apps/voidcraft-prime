package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * A target's exterior shell as a Helm seat has been shown it (ADR-0134's silhouette; ADR-0095 Amendment 1): the
 * centre of each shell cell, as an offset from the target's hull box centre along the target's own axes, in world
 * metres, and the cells' size. A belief, not a reading: it is the silhouette the seat's own scan earned, carried to
 * where the seat believes the target is, and it is as coarse as that silhouette (16 or 32 cells along the hull's
 * longest side). Immutable.
 *
 * @param cellMetres the length of a cell's side, metres, positive
 * @param offsets each cell's offset, three values a cell (x, y, z), finite
 */
public record HullOutline(double cellMetres, double[] offsets) {

    /** The most cells an outline holds: every cell of the finest silhouette's grid. */
    public static final int MAX_CELLS = 32 * 32 * 32;

    public HullOutline {
        if (!(cellMetres > 0.0) || !Double.isFinite(cellMetres)) {
            throw new IllegalArgumentException("cell size must be finite and positive, got " + cellMetres);
        }
        Objects.requireNonNull(offsets, "offsets");
        if (offsets.length % 3 != 0) {
            throw new IllegalArgumentException("three values a cell, got " + offsets.length);
        }
        if (offsets.length / 3 > MAX_CELLS) {
            throw new IllegalArgumentException("at most " + MAX_CELLS + " cells, got " + offsets.length / 3);
        }
        for (double value : offsets) {
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("offsets must be finite");
            }
        }
        offsets = offsets.clone();
    }

    /** @return the offsets, a copy */
    @Override
    public double[] offsets() {
        return offsets.clone();
    }

    /** @return how many cells it holds */
    public int cells() {
        return offsets.length / 3;
    }

    /**
     * @param cell a cell, 0 to {@link #cells()} - 1
     * @return its offset from the box's centre, along the target's axes, in world metres
     */
    public ModelVector offset(int cell) {
        Objects.checkIndex(cell, cells());
        return new ModelVector(offsets[3 * cell], offsets[3 * cell + 1], offsets[3 * cell + 2]);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof HullOutline that && cellMetres == that.cellMetres
                && java.util.Arrays.equals(offsets, that.offsets);
    }

    @Override
    public int hashCode() {
        return 31 * Double.hashCode(cellMetres) + java.util.Arrays.hashCode(offsets);
    }

    @Override
    public String toString() {
        return "HullOutline[" + cells() + " cells of " + cellMetres + " m]";
    }
}
