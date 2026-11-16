package dev.voidcraft.adapter.vs;

import java.util.Objects;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3d;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;

/**
 * Issue #39: forgets which ship an entity last stood on. Valkyrien Skies 2.4.11 drags an entity by the change in its
 * last ship's transform between ticks; after that ship is teleported (a planet transfer, or the developer's fixture
 * park) the change is the whole jump, and the entity was flung by it, sweeping its collision box across a million
 * blocks of chunks in one tick (seen live: a 60 s tick and the watchdog). Called when the entity is placed aboard
 * by teleport, and for a few ticks after, so the dragger starts afresh from where it now stands.
 */
public final class VsEntityDragging {
    private VsEntityDragging() { }

    /** Clears the drag state; a later stand on a ship sets it again in the ordinary way. */
    public static void forget(Entity entity) {
        if (!(Objects.requireNonNull(entity, "entity") instanceof IEntityDraggingInformationProvider provider)) {
            return;
        }
        EntityDraggingInformation information = provider.getDraggingInformation();
        information.setLastShipStoodOn(null);
        information.setTicksSinceStoodOnShip(EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES);
        information.setAddedMovementLastTick(new Vector3d());
        information.setAddedYawRotLastTick(0);
        information.setRelativePositionOnShip(null);
        information.setServerRelativePlayerPosition(null);
    }
}
