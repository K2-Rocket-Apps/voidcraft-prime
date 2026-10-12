package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * A vessel bound to a ship (ADR-0109 D11), durable in {@code space-objects.dat}: the vessel key and the ship's
 * Voidcraft identity, resolved through the Ship API each pass and never through an engine type.
 *
 * @param vessel the declared vessel
 * @param ship the ship it tracks; never one in the band no adapter mints, since that names no hull
 */
public record VesselBinding(CelestialKey vessel, ShipKey ship) {

    public VesselBinding {
        Objects.requireNonNull(vessel, "vessel");
        Objects.requireNonNull(ship, "ship");
        if (!vessel.isReplicable()) {
            throw new IllegalArgumentException("a vessel's key must be one a client can be told about: " + vessel);
        }
        if (ship.reserved()) {
            throw new IllegalArgumentException("a reserved ship key names no hull: " + ship);
        }
    }
}
