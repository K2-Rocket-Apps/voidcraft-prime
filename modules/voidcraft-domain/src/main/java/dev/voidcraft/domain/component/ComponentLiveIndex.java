package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;

/**
 * A non-vetoing commit listener with the extra lifecycle signals needed to mirror registry membership.
 * Loading and unloading records are deliberately distinct from creating and destroying components.
 */
public interface ComponentLiveIndex extends ComponentListener {

    /** Includes records already live when the index subscribes. */
    void loaded(ComponentRecord record);

    /** Drop one ship on unload or retirement. */
    void unloaded(ShipKey ship);

    /** Clear the index alongside a discarded registry. */
    void abandoned();
}
