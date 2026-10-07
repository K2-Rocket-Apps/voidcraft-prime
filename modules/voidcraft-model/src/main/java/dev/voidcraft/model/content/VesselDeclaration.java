package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.Objects;

/**
 * A vessel a content pack or an operator declares (ADR-0109 D11): a key a ship can be bound to, and the look a client
 * draws it with from afar.
 *
 * <p>It has no position. A vessel is a <i>tracked reference to a ship that already exists</i>, so where it is, and how
 * big, is the ship's, read each pass through the Ship API; what content states is only that the vessel exists and what
 * it looks like. Nothing here can spawn a ship (Issue #414).
 *
 * @param key the vessel's identity, which a binding and a sky entry both carry
 * @param appearance how a client draws it from afar
 */
public record VesselDeclaration(CelestialKey key, SkyAppearance appearance) {

    public VesselDeclaration {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(appearance, "appearance");
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("a vessel's key must be one a client can be told about: " + key);
        }
    }
}
