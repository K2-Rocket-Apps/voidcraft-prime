package dev.voidcraft.model.combat;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * One piece of core equipment a lost capability lost, and why: the component provenance a
 * mission kill or destruction names.
 *
 * @param component the component
 * @param type its component type
 * @param cell its ship-local cell
 * @param capability the capability it served
 * @param loss how it is lost
 * @param struck the committed damage that last struck it, when any did
 */
public record LostEquipment(
        ComponentKey component,
        ComponentTypeId type,
        BlockCell cell,
        CombatCapability capability,
        EquipmentLoss loss,
        Optional<StrikeProvenance> struck) {

    public LostEquipment {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(loss, "loss");
        Objects.requireNonNull(struck, "struck");
    }
}
