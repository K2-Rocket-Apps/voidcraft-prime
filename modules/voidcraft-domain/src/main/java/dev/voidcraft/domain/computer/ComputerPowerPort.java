package dev.voidcraft.domain.computer;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/** Answers whether the authoritative power solve served one computer core (ADR-0136 D2). */
@FunctionalInterface
public interface ComputerPowerPort {

    /** For fixtures that compose no power simulation. */
    ComputerPowerPort ALWAYS_POWERED = (ship, core) -> true;

    /**
     * @param ship the core's ship
     * @param core the core component
     * @return true only when its attached load received watts in the last allocation
     */
    boolean powered(ShipKey ship, ComponentKey core);

    /**
     * A read-only port over the latest authoritative allocation.
     *
     * @param allocation the power allocator whose P5 result is the source of truth
     * @return the port
     */
    static ComputerPowerPort ofAllocation(PowerAllocationSystem allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return (ship, core) -> {
            Optional<PowerAllocationView> view = allocation.last(ship);
            if (view.isEmpty()) {
                return false;
            }
            PowerConsumerShare share = view.get().attached().get(core);
            return share != null && share.served() > 0;
        };
    }
}
