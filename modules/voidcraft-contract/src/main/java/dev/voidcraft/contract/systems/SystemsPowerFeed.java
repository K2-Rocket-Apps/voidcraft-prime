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
 *     {@link ShipSystemsProjection#DISPLAY_STEP_PERMILLE} steps; at zero demand, 1000 when it could
 *     have been fed and 0 when the allocation named a reason it could not (ADR-0064)
 * @param shed why it was given less than it asked for, or at zero demand why it could not have been
 *     fed; {@link PowerShedReason#NONE} when it was fed
 */
public record SystemsPowerFeed(int demandWatts, int servedPermille, PowerShedReason shed) {

    public SystemsPowerFeed {
        Objects.requireNonNull(shed, "shed");
        ShipSystemsProjection.requireRange(demandWatts, 0, Integer.MAX_VALUE, "demandWatts");
        ShipSystemsProjection.requirePermille(servedPermille, "servedPermille");
    }

    /**
     * Whether the component was given everything it asked for, and was not named as shed: an idle
     * load on a network with nothing left to give is not fed, whatever it asked for this tick.
     *
     * @return true when fully fed
     */
    public boolean fed() {
        return servedPermille == ShipSystemsProjection.FULL_PERMILLE && shed == PowerShedReason.NONE;
    }
}
