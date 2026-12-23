package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/** Answers whether the authoritative power solve served one hull-camera component. */
@FunctionalInterface
public interface HullCameraPowerPort {

    /** Test-only port for fixtures that do not compose a power simulation. */
    HullCameraPowerPort ALWAYS_POWERED = (ship, camera) -> true;

    /**
     * Whether the current allocation served a selected camera.
     *
     * @param ship owner of the camera
     * @param camera selected camera component
     * @return true only when its attached load received watts
     */
    boolean powered(ShipKey ship, ComponentKey camera);

    /**
     * Whether this ship's power has been worked out since she was last loaded or moved: until then nothing is served,
     * and that says nothing about her plant.
     *
     * @param ship the ship
     * @return false while the first allocation is still to come
     */
    default boolean known(ShipKey ship) {
        return true;
    }

    /**
     * Builds a read-only adapter over the latest authoritative allocation.
     *
     * @param allocation power allocator whose P5 result is the source of truth
     * @return camera power query port
     */
    static HullCameraPowerPort ofAllocation(PowerAllocationSystem allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return new HullCameraPowerPort() {
            @Override
            public boolean powered(ShipKey ship, ComponentKey camera) {
                Optional<PowerAllocationView> view = allocation.last(ship);
                if (view.isEmpty()) {
                    return false;
                }
                PowerConsumerShare share = view.get().attached().get(camera);
                return share != null && share.served() > 0;
            }

            @Override
            public boolean known(ShipKey ship) {
                return allocation.last(ship).isPresent();
            }
        };
    }
}
