package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collection;
import java.util.List;

/** Finds the pieces that came loose from a body when some of its blocks went. */
final class LoosePieces {

    private final EngineBody body;
    /** How many blocks were looked at, to see that a small hole in a big hull costs little. */
    int looked;

    LoosePieces(EngineBody body) {
        this.body = body;
    }

    /**
     * The pieces that hang on nothing any more, without the biggest one, which is still the body. The cells of a piece
     * are in cell order, and the pieces in the order of their first cells.
     *
     * @param lost cells the body had before and has no more
     */
    List<List<BlockCell>> find(Collection<BlockCell> lost) {
        return List.of();
    }
}
