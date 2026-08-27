package dev.voidcraft.domain.repair;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;

/** Narrow authoritative surface for the repair system's hazard-suppression work order. */
public interface RepairHazardPort {

    /** Whether a suppressible hazard currently occupies the cell. */
    boolean activeAt(ShipKey ship, BlockCell cell);

    /** Removes the current suppressible hazard as the committed repair outcome. */
    boolean suppress(ShipKey ship, BlockCell cell);
}
