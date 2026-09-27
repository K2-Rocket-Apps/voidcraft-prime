package dev.voidcraft.contract.systems;

import dev.voidcraft.model.power.PowerShedReason;
import java.util.Objects;

/**
 * How one component was fed by the publishing tick's committed power allocation.
 *
 * <p>Only a component the allocation actually names carries one: a consuming node, or a load such
 * as a beam mount attached to one by adjacency. A generator, conduit or door has no share and
 * carries none, rather than a zero that would read as "starved".
 *
 * @param demandWatts what the component asked for, in watts
 * @param servedPermille the share of that demand it was given, in
 *     {@link ShipSystemsProjection#DISPLAY_STEP_PERMILLE} steps; 1000 when the demand was zero
 * @param shed why it was given less than it asked for; {@link PowerShedReason#NONE} when it was not
 */
public record SystemsPowerFeed(int demandWatts, int servedPermille, PowerShedReason shed) {

    public SystemsPowerFeed {
        Objects.requireNonNull(shed, "shed");
        ShipSystemsProjection.requireRange(demandWatts, 0, Integer.MAX_VALUE, "demandWatts");
        ShipSystemsProjection.requirePermille(servedPermille, "servedPermille");
    }

    /**
     * Whether the component was given everything it asked for.
     *
     * @return true when fully fed
     */
    public boolean fed() {
        return servedPermille == ShipSystemsProjection.FULL_PERMILLE;
    }
}
