package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Whether the power network is currently serving one sensor array.
 *
 * <p>Issue #16 allocates watts and may shed a load; a shed array is physically off, and an array
 * that is off returns nothing. Asking through a one-method port rather than reaching into the
 * allocation system keeps the sweep's dependency to the single bit it actually uses, and lets a
 * test drive a brown-out without standing up a power network.
 */
@FunctionalInterface
public interface SensorPowerPort {

    /** A ship with no power simulation: every array is served. Useful only in tests and fixtures. */
    SensorPowerPort ALWAYS_POWERED = (ship, array) -> true;

    /**
     * Whether this array is being served.
     *
     * @param ship the array's ship
     * @param array the array
     * @return true when the array has power
     */
    boolean powered(ShipKey ship, ComponentKey array);

    /**
     * The production binding: an array is powered when the last allocation actually served it.
     *
     * <p>Served rather than demanded, which is the distinction that makes a brown-out visible. An
     * array that asked for watts and did not get them is off, and Issue #16's allocator is the only
     * thing that knows which of those happened.
     *
     * <p>A ship with no published allocation yet — one that has just become active, or one whose
     * solve was degraded — reports every array unpowered. That direction is deliberate: a sweep
     * that ran on an unsolved ship would be a sweep on unknown power, and a missing contact is a
     * safer failure than a contact the ship could not actually afford.
     *
     * @param allocation the authoritative power allocation system
     * @return a port backed by it
     */
    static SensorPowerPort ofAllocation(PowerAllocationSystem allocation) {
        Objects.requireNonNull(allocation, "allocation");
        return (ship, array) -> {
            Optional<PowerAllocationView> view = allocation.last(ship);
            if (view.isEmpty()) {
                return false;
            }
            PowerConsumerShare share = view.get().attached().get(array);
            return share != null && share.served() > 0;
        };
    }
}
