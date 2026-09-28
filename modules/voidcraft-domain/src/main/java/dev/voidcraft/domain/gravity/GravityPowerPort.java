package dev.voidcraft.domain.gravity;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/** Answers whether the authoritative power solve served one gravity generator. */
@FunctionalInterface
public interface GravityPowerPort {

    /** For fixtures that compose no power simulation. */
    GravityPowerPort ALWAYS_POWERED = (ship, generator) -> true;

    /**
     * @param ship the generator's ship
     * @param generator the generator component
     * @return true only when its attached load received watts in the last allocation
     */
    boolean powered(ShipKey ship, ComponentKey generator);

    /**
     * A read-only port over the latest authoritative allocation.
     *
     * @param allocation the power allocator whose P5 result is the source of truth
     * @return the port
     */
    static GravityPowerPort ofAllocation(PowerAllocationSystem allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return (ship, generator) -> {
            Optional<PowerAllocationView> view = allocation.last(ship);
            if (view.isEmpty()) {
                return false;
            }
            PowerConsumerShare share = view.get().attached().get(generator);
            return share != null && share.served() > 0;
        };
    }
}
