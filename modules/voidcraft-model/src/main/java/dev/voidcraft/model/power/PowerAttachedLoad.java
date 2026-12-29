package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * A demand that is not itself a power-graph node, attached by ship-local adjacency.
 *
 * <p>Issue #12 thrusters cannot carry a second extension, so they are not power nodes. P5 still
 * has to feed them: this load names the actuator, the cell it occupies, the watts it would draw
 * at full availability, and the priority band it sheds in. Face-adjacency (or occupying the same
 * cell) to a conducting published node joins the load to that node's network; otherwise the
 * demand is isolated and the actuator's power fraction is zero.
 *
 * @param key the consuming component
 * @param cell ship-local placement
 * @param demandWatts non-negative rated draw this tick, before transients
 * @param priority shedding band
 * @param lifeSupport whether the consuming component is a life support unit
 */
public record PowerAttachedLoad(
        ComponentKey key, BlockCell cell, int demandWatts, PowerPriority priority, boolean lifeSupport) {

    public PowerAttachedLoad(ComponentKey key, BlockCell cell, int demandWatts, PowerPriority priority) {
        this(key, cell, demandWatts, priority, false);
    }

    public PowerAttachedLoad {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(priority, "priority");
        if (demandWatts < 0) {
            throw new IllegalArgumentException(
                    "attached demand must not be negative, got " + demandWatts);
        }
    }
}
