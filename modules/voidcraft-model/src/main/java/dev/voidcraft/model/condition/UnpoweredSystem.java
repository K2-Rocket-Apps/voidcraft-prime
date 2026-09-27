package dev.voidcraft.model.condition;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One piece of equipment that is not itself destroyed or offline but was not fed this tick, and the
 * allocation's own reason why: offline because of damage (or a shortfall) somewhere upstream of it.
 *
 * <p>This is what separates "needs repair" from "needs power". Nothing here is a work order: the
 * equipment is intact, and the repair it waits on is to the conduit, generator or cable upstream.
 *
 * @param component the equipment
 * @param type its component type
 * @param cell its ship-local cell
 * @param reason the committed allocation's shed reason; never {@link PowerShedReason#NONE}
 */
public record UnpoweredSystem(ComponentKey component, ComponentTypeId type, BlockCell cell, PowerShedReason reason) {

    public UnpoweredSystem {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(reason, "reason");
        if (reason == PowerShedReason.NONE) {
            throw new IllegalArgumentException("fed equipment is not unpowered");
        }
    }
}
