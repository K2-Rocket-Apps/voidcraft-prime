package dev.voidcraft.engine.material;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * What else the world needs to know of a block. No solver reads these. They are empty until something uses them.
 *
 * @param afterTouch   the block a touch leaves, such as dirt where grass was scraped
 * @param afterBreak   the block a break leaves, such as rubble
 * @param farLook      the block it is drawn as from far away
 * @param floats       whether a loose one floats
 * @param leavesWater  whether water stays where it was
 * @param fluidDensity in kilograms for each cubic metre, for a fluid
 * @param waterDrag    the drag number of its flat face in water
 */
public record Leftovers(Optional<BlockTypeId> afterTouch, Optional<BlockTypeId> afterBreak,
        Optional<BlockTypeId> farLook, Optional<Boolean> floats, Optional<Boolean> leavesWater,
        OptionalDouble fluidDensity, OptionalDouble waterDrag) {

    /** Nothing is known yet. */
    public static final Leftovers UNKNOWN = new Leftovers(Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), OptionalDouble.empty(), OptionalDouble.empty());

    public Leftovers {
        Objects.requireNonNull(afterTouch, "afterTouch");
        Objects.requireNonNull(afterBreak, "afterBreak");
        Objects.requireNonNull(farLook, "farLook");
        Objects.requireNonNull(floats, "floats");
        Objects.requireNonNull(leavesWater, "leavesWater");
        Objects.requireNonNull(fluidDensity, "fluidDensity");
        Objects.requireNonNull(waterDrag, "waterDrag");
    }
}
