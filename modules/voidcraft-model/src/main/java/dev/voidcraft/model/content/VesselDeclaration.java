package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.Objects;
import java.util.Optional;

/**
 * A vessel a content pack or an operator declares (ADR-0109 D11): a key a ship can be bound to, and the look a client
 * draws it with from afar.
 *
 * <p>It has no position of its own. A vessel is a <i>tracked reference to a ship</i>, so where it is, and how big, is
 * the ship's, read each pass through the Ship API; what content states is that the vessel exists and what it looks
 * like. Whether the ship already exists is the {@link #spawn()}: absent, the ship is whatever an operator binds the key
 * to; present, the framework builds it once from a template (Issue #414, ADR-0111) and binds it, and then leaves it
 * alone.
 *
 * @param key the vessel's identity, which a binding and a sky entry both carry; whether a client can be told about it
 *     is the catalog's decision, as for every other element
 * @param appearance how a client draws it from afar
 * @param spawn what to build, where, and under which revision; empty for a vessel whose ship already exists
 */
public record VesselDeclaration(CelestialKey key, SkyAppearance appearance, Optional<VesselSpawn> spawn) {

    public VesselDeclaration {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(appearance, "appearance");
        Objects.requireNonNull(spawn, "spawn");
    }

    /**
     * A tracked vessel with nothing to build: slice 3's declaration.
     *
     * @param key the vessel's identity
     * @param appearance how a client draws it from afar
     */
    public VesselDeclaration(CelestialKey key, SkyAppearance appearance) {
        this(key, appearance, Optional.empty());
    }
}
