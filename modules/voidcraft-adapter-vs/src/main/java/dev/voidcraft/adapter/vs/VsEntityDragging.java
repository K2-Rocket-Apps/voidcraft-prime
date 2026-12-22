package dev.voidcraft.adapter.vs;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;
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

    /**
     * The ship whose deck an entity stands on, or stood on a moment ago and still moves with.
     *
     * @param entity the entity
     * @return the ship's engine id, empty when no ship carries it
     */
    public static OptionalLong carrier(Entity entity) {
        if (!(Objects.requireNonNull(entity, "entity") instanceof IEntityDraggingInformationProvider provider)
                || !provider.getDraggingInformation().isEntityBeingDraggedByAShip()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(provider.getDraggingInformation().getLastShipStoodOn());
    }

    /**
     * Where a player a ship carries stands on her, as their own client last said.
     *
     * @param ship the ship's engine id
     * @param feet their feet in her frame, empty until the client has said
     * @param attitude her attitude, ship to world
     */
    public record Footing(long ship, Optional<Vector3d> feet, Quaterniondc attitude) {
    }

    /**
     * @param player a player
     * @return where they stand on the ship that carries them, empty when none does
     */
    public static Optional<Footing> footing(ServerPlayer player) {
        OptionalLong carrier = carrier(player);
        Ship ship = carrier.isEmpty() ? null : ValkyrienSkies.getShipById(player.level(), carrier.getAsLong());
        if (ship == null) {
            return Optional.empty();
        }
        Vector3dc feet = ((IEntityDraggingInformationProvider) player).getDraggingInformation()
                .getServerRelativePlayerPosition();
        return Optional.of(new Footing(ship.getId(), Optional.ofNullable(feet).map(Vector3d::new),
                ship.getTransform().getShipToWorldRotation()));
    }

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
