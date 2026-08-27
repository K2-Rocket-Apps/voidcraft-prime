package dev.voidcraft.domain.repair;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;

/** Authoritative reactor-cooling fault surface used by physical coolant repair work. */
public interface RepairCoolantPort {

    /** Whether the named physical reactor component currently carries cooling-path damage. */
    boolean needsRepair(ShipHandle ship, ComponentKey component);

    /** Clears the retained cooling-path damage as the committed P8 repair outcome. */
    boolean repair(ShipHandle ship, ComponentKey component, TickStamp tick);
}
