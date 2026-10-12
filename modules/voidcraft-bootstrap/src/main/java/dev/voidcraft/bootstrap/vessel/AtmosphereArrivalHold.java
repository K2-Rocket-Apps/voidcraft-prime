package dev.voidcraft.bootstrap.vessel;

import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.vessel.ArrivalHold;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/** The atmosphere system's arrival hold, so a hull's rooms are given air only once it is whole (Issue #279). */
public final class AtmosphereArrivalHold implements ArrivalHold {

    private final CompartmentAtmosphereSystem atmosphere;

    /** @param atmosphere the system whose hold it is */
    public AtmosphereArrivalHold(CompartmentAtmosphereSystem atmosphere) {
        this.atmosphere = Objects.requireNonNull(atmosphere, "atmosphere");
    }

    @Override
    public void hold(ShipKey ship) {
        atmosphere.holdArrival(ship);
    }

    @Override
    public void arrived(ShipKey ship) {
        atmosphere.arrived(ship);
    }
}
