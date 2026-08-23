package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;

/** Shared helpers for compartment topology tests. */
final class CompartmentTestSupport {

    static final ShipKey SHIP = new ShipKey(27L);
    static final int BIG_BUDGET = 1 << 20;

    private CompartmentTestSupport() {
    }

    static CompartmentGrid grid() {
        return new CompartmentGrid(SHIP);
    }

    /**
     * Apply writes to the grid and let every engine observe the effective ones.
     *
     * @param grid the live grid
     * @param writes the batch
     * @param engines observers already attached to the grid
     */
    static void apply(CompartmentGrid grid, List<CellWrite> writes, CompartmentEngine... engines) {
        for (CellWrite write : writes) {
            CellState previous = grid.apply(write);
            if (!previous.equals(write.state())) {
                for (CompartmentEngine engine : engines) {
                    engine.onWrite(write.cell(), previous, write.state());
                }
            }
        }
    }

    static void write(
            CompartmentGrid grid, BlockCell cell, CellState state, CompartmentEngine... engines) {
        apply(grid, List.of(new CellWrite(cell, state)), engines);
    }

    /** Drain one engine with a large budget and return its committed view. */
    static CompartmentPublishedView converge(CompartmentEngine engine) {
        engine.drain(BIG_BUDGET);
        return engine.view();
    }
}
