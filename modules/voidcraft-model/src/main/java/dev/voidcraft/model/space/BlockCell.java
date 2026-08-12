package dev.voidcraft.model.space;

/**
 * A ship-local integer block coordinate.
 *
 * <p>A cell occupies the unit cube reaching from {@link #cornerInModel()} to one metre further
 * along each axis, so its centre is half a metre from its corner. Mixing the two is the classic
 * half-block error in hit mapping, and both are named here so neither has to be inferred.
 *
 * @param x the cell's x index
 * @param y the cell's y index
 * @param z the cell's z index
 */
public record BlockCell(int x, int y, int z) implements SpatialValue {

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.BLOCK;
    }

    /**
     * The model-space corner of this cell: the integer coordinate itself.
     *
     * @return the minimum corner in model space
     */
    public ModelPoint cornerInModel() {
        return new ModelPoint(x, y, z);
    }

    /**
     * The model-space centre of this cell.
     *
     * @return the centre in model space
     */
    public ModelPoint centreInModel() {
        return new ModelPoint(x + 0.5, y + 0.5, z + 0.5);
    }

    /**
     * This cell displaced by whole cells.
     *
     * @param dx cells along x
     * @param dy cells along y
     * @param dz cells along z
     * @return the displaced cell
     */
    public BlockCell offset(int dx, int dy, int dz) {
        try {
            return new BlockCell(Math.addExact(x, dx), Math.addExact(y, dy), Math.addExact(z, dz));
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException(
                    "offsetting " + this + " by (" + dx + ", " + dy + ", " + dz
                            + ") leaves block index range", overflow);
        }
    }

    @Override
    public String toString() {
        return "cell(" + x + ", " + y + ", " + z + ")";
    }
}
