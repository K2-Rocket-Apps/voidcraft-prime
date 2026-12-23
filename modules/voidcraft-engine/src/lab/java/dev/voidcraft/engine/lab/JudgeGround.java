package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashSet;
import java.util.Set;

/** The judge's own copy of the ground: the source, less the cells the changes say are gone. */
final class JudgeGround {

    private final GroundSource source;
    private final int top;
    private final Set<BlockCell> broken = new HashSet<>();

    JudgeGround(GroundSource source, int top) {
        this.source = source;
        this.top = top;
    }

    /** The highest place there can be ground. */
    int top() {
        return top;
    }

    boolean solid(int x, int y, int z) {
        if (y >= top || !broken.isEmpty() && broken.contains(new BlockCell(x, y, z))) {
            return false;
        }
        GroundState state = source.state(x, y, z);
        return state == GroundState.BREAKABLE || state == GroundState.RIGID;
    }

    /** Takes a cell away and gives the number of its row, or 0 when it was not there or may not break. */
    int take(BlockCell cell) {
        if (!solid(cell.x(), cell.y(), cell.z())
                || source.state(cell.x(), cell.y(), cell.z()) != GroundState.BREAKABLE) {
            return 0;
        }
        broken.add(cell);
        return source.material(cell.x(), cell.y(), cell.z());
    }

    int broken() {
        return broken.size();
    }
}
