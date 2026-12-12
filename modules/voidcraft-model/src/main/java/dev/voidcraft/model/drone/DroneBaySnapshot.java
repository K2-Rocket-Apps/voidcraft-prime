package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;
import java.util.Optional;

/**
 * One bay as saved: its site and any fabrication order. An order's materials were reserved from the locker when it
 * was placed, so they are saved as part of the order and not in the locker: a load neither refunds nor re-reserves
 * them.
 *
 * @param site where it stands
 * @param order the drone it is fabricating, if any
 * @param orderProgressTicks how far that order has run
 */
public record DroneBaySnapshot(DroneBaySite site, Optional<ComponentGrade> order, int orderProgressTicks) {

    public DroneBaySnapshot {
        Objects.requireNonNull(site, "site");
        Objects.requireNonNull(order, "order");
        int limit = order.map(grade -> DroneClass.of(grade).fabricationTicks()).orElse(0);
        if (orderProgressTicks < 0 || orderProgressTicks > limit) {
            throw new IllegalArgumentException("fabrication progress out of range");
        }
    }
}
