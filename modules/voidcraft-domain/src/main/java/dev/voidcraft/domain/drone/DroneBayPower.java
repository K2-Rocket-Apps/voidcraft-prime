package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;

/** P3 declares the active drive/charger load; P6 only spends watts that arrived at the fitted graph node. */
public final class DroneBayPower implements DronePowerPort {
    private final PowerAllocationSystem allocation;
    private final Map<ShipKey, Map<ComponentKey, Integer>> wanted = new HashMap<>();

    public DroneBayPower(PowerAllocationSystem allocation) {
        this.allocation = allocation;
    }

    @Override
    public boolean draw(ShipKey ship, DroneBaySite bay, int watts, TickStamp tick) {
        ComponentKey drive = bay.powerConsumer().orElse(null);
        if (drive == null) {
            return false;
        }
        // Standby is the feed's permanent baseline. Simultaneous active draws (e.g. pumping while
        // holding a lift) must be served together and are each charged exactly once this tick.
        int total = watts == STANDBY_WATTS ? watts
                : wanted.computeIfAbsent(ship, ignored -> new HashMap<>()).merge(drive, watts, Math::addExact);
        return servedWatts(ship, bay) >= total;
    }

    public int servedWatts(ShipKey ship, DroneBaySite bay) {
        return bay.powerConsumer().flatMap(key -> allocation.last(ship).filter(view -> view.solvable())
                .map(view -> view.consumers().get(PowerNodeId.ofComponent(key))))
                .map(share -> share.served()).orElse(0);
    }

    public void declareDemand(ShipHandle ship) {
        var demands = wanted.remove(ship.ship());
        if (demands != null) {
            demands.forEach((drive, watts) -> allocation.reserveTransient(ship, drive, watts - STANDBY_WATTS));
        }
    }

    public void forget(ShipKey ship) {
        wanted.remove(ship);
    }
}
