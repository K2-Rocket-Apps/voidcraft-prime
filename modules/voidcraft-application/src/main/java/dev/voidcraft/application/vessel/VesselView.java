package dev.voidcraft.application.vessel;

import dev.voidcraft.domain.vessel.VesselCause;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * What the spawner knows about one vessel, for a status line.
 *
 * @param key the vessel's content key
 * @param revision the declared revision
 * @param state {@code WAITING}, {@code BUILDING}, {@code STANDING}, {@code UNRESOLVED}, {@code REMOVED} or
 *     {@code UNDECLARED}
 * @param cause why it is waiting or unresolved, when it is
 * @param ship the ship carrying its label, when it has one
 * @param drifted whether the declaration no longer says what the ledger recorded when the ship was built
 */
public record VesselView(
        CelestialKey key, int revision, String state, Optional<VesselCause> cause, Optional<ShipKey> ship,
        boolean drifted) {

    public VesselView {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(ship, "ship");
    }
}
