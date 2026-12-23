package dev.voidcraft.engine.contact;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import java.util.Objects;

/**
 * How many blocks each whole plane across a body still has. It is kept for the research into hulls that snap.
 *
 * @param along  the axis the planes stand across, as the facing toward its positive end
 * @param first  the cell number of the first plane
 * @param blocks the blocks in each plane from there on
 */
public record PlaneSums(BodyId body, BlockFacing along, int first, List<Integer> blocks) {

    public PlaneSums {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(along, "along");
        blocks = List.copyOf(blocks);
    }
}
