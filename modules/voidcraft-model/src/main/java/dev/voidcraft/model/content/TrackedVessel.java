package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * A declared vessel that is bound to a ship which resolves right now (ADR-0109 D11): the tracked reference the sky
 * projects. A vessel whose ship is unloaded, destroyed or in another dimension is not tracked, though its binding is
 * kept.
 *
 * @param key the vessel's identity
 * @param ship the ship it is bound to
 * @param pose where that ship is and how big
 * @param appearance how a client draws it from afar
 */
public record TrackedVessel(CelestialKey key, ShipKey ship, VesselPose pose, SkyAppearance appearance) {

    public TrackedVessel {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(pose, "pose");
        Objects.requireNonNull(appearance, "appearance");
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("a vessel's key must be one a client can be told about: " + key);
        }
    }
}
