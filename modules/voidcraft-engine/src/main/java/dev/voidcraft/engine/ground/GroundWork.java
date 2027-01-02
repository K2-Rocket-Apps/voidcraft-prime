package dev.voidcraft.engine.ground;

import dev.voidcraft.model.space.BlockCell;
import java.util.List;

/**
 * The ground one contact group has changed. Each group keeps its own list, because the ground source itself stays
 * frozen. It is empty until ground can break.
 *
 * @param broken cells that are gone
 * @param packed cells that were pushed down and are still there
 */
public record GroundWork(List<BlockCell> broken, List<BlockCell> packed) {

    public static final GroundWork NONE = new GroundWork(List.of(), List.of());

    public GroundWork {
        broken = List.copyOf(broken);
        packed = List.copyOf(packed);
    }
}
