package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;

/** The narrow P8 mutation boundary Issue #30 needs from compartment topology. */
public interface DoorMutationPort {

    ComponentResult<ComponentRecord> setDoorControl(
            ShipHandle ship,
            ComponentKey door,
            ComponentRevision expectedRevision,
            DoorExtension next,
            TickStamp tick);
}
