package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The judge's own copy of the ground: the source, less the cells the changes say are gone or pushed in. */
final class JudgeGround {

    private final GroundSource source;
    private final int top;
    private final Set<BlockCell> broken = new HashSet<>();
    final Map<BlockCell, Double> wear = new HashMap<>();
    private final Map<BlockCell, CellDepth> depths = new HashMap<>();
    /** How often anything about the ground changed. */
    long changed;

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
        wear.remove(cell);
        depths.remove(cell);
        changed++;
        return source.material(cell.x(), cell.y(), cell.z());
    }

    /** Notes how worn a cell is and which of its faces is pushed in. Returns false when there is none that may be. */
    boolean damage(BlockCell cell, double worn, CellDepth depth) {
        if (!solid(cell.x(), cell.y(), cell.z())
                || source.state(cell.x(), cell.y(), cell.z()) != GroundState.BREAKABLE) {
            return false;
        }
        wear.put(cell, worn);
        depths.put(cell, depth);
        changed++;
        return true;
    }

    /** How far a cell is pushed in, or null when it is whole. */
    CellDepth depth(int x, int y, int z) {
        return depths.isEmpty() ? null : depths.get(new BlockCell(x, y, z));
    }

    int row(BlockCell cell) {
        return source.material(cell.x(), cell.y(), cell.z());
    }

    int broken() {
        return broken.size();
    }
}
