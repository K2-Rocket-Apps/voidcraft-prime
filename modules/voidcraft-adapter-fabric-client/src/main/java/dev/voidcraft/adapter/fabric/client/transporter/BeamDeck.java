package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterEmitterBlock;
import java.util.Objects;
import java.util.function.IntFunction;

/**
 * What hangs over a beam's feet (#1114): up to {@value #CELLS} cells of the level's stored blocks, read once a tick. A
 * transporter emitter facing down gives its lens, the underside of its plate; otherwise the first block with collision
 * gives its underside; otherwise the beam is open to {@value #OPEN_METRES} m. On a ship the cells are hers, in the
 * coordinates the level stores her blocks at, so the search runs up her own deck whatever her attitude.
 *
 * <p>The search is pure, over whatever column of cells it is given; {@link Reader} reads a level's.
 */
final class BeamDeck {

    /** How many cells over the feet are looked at. */
    static final int CELLS = 7;

    /** The headroom of a beam with nothing over it, metres. */
    static final double OPEN_METRES = CELLS;

    /** The underside of a facing-down emitter's plate, as a share of its cell: the cell's top less the plate. */
    static final double LENS = 1.0 - TransporterEmitterBlock.PLATE_PIXELS / 16.0;

    private BeamDeck() {
    }

    /**
     * What is over a beam.
     *
     * @param headroom metres from the feet to the lens or the ceiling, at most {@value #OPEN_METRES}
     * @param emitter whether it is an emitter's lens
     * @param cell the height of the cell found, in the column's own coordinates, or {@link #NO_CELL} when open
     */
    record Overhead(double headroom, boolean emitter, int cell) {
    }

    /** The cell of an open beam: none found. */
    static final int NO_CELL = Integer.MIN_VALUE;

    /**
     * One cell of the column.
     *
     * @param solid whether it has collision
     * @param underside the lowest point of its collision, as a share of the cell from its floor
     * @param emitter whether it is an emitter facing down
     */
    record Cell(boolean solid, double underside, boolean emitter) {

        /** A cell nothing collides with. */
        static final Cell OPEN = new Cell(false, 1.0, false);

        /** An emitter facing down, its lens at the plate's underside. */
        static final Cell EMITTER = new Cell(true, LENS, true);

        /**
         * @param underside the lowest point of its collision, as a share of the cell
         * @return a cell with collision
         */
        static Cell solid(double underside) {
            return new Cell(true, underside, false);
        }
    }

    /**
     * Searches upward from the feet.
     *
     * @param feetY the feet, metres up the column's axis
     * @param column the cell so many over the one the feet are in: 0 is theirs
     * @return what is over them
     */
    static Overhead search(double feetY, IntFunction<Cell> column) {
        Objects.requireNonNull(column, "column");
        double floor = Math.floor(feetY);
        for (int up = 0; up < CELLS; up++) {
            Cell cell = column.apply(up);
            if (cell == null || !cell.solid()) {
                continue;
            }
            double underside = floor + up + cell.underside();
            if (underside > feetY + 1e-6) {
                return new Overhead(Math.min(OPEN_METRES, underside - feetY), cell.emitter(), (int) floor + up);
            }
        }
        return new Overhead(OPEN_METRES, false, NO_CELL);
    }

    /** Reads the column over a beam's feet from a client level. */
    static final class Reader {

        private Reader() {
        }

        /**
         * @param level the client level
         * @param x the feet, where the level stores the blocks there: the world, or a ship's own coordinates
         * @param y the same
         * @param z the same
         * @return what is over them
         */
        static Overhead over(net.minecraft.world.level.Level level, double x, double y, double z) {
            net.minecraft.core.BlockPos feet = net.minecraft.core.BlockPos.containing(x, y, z);
            net.minecraft.core.BlockPos.MutableBlockPos at = new net.minecraft.core.BlockPos.MutableBlockPos();
            return search(y, up -> {
                at.set(feet.getX(), feet.getY() + up, feet.getZ());
                net.minecraft.world.level.block.state.BlockState state = level.getBlockState(at);
                if (state.getBlock() instanceof TransporterEmitterBlock
                        && state.getValue(TransporterEmitterBlock.FACING) == net.minecraft.core.Direction.DOWN) {
                    return Cell.EMITTER;
                }
                net.minecraft.world.phys.shapes.VoxelShape shape = state.getCollisionShape(level, at);
                return shape.isEmpty() ? Cell.OPEN
                        : Cell.solid(shape.min(net.minecraft.core.Direction.Axis.Y));
            });
        }
    }
}
