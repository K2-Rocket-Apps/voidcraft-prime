package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;

/** Slice 3's vessel-to-ship binding, as the spawner needs it (ADR-0109 D11). */
public interface VesselBindings {

    /**
     * Binds a vessel to a ship, idempotently.
     *
     * @param vessel the declared vessel
     * @param ship the ship it tracks
     * @return whether the vessel is bound to that ship afterwards
     */
    boolean bind(CelestialKey vessel, ShipKey ship);

    /** @param vessel the vessel to stop tracking; no effect when it is not bound */
    void unbind(CelestialKey vessel);

    /**
     * @param vessel a vessel
     * @return the ship it is bound to, if any
     */
    Optional<ShipKey> boundTo(CelestialKey vessel);
}
