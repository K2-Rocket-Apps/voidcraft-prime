package dev.voidcraft.domain.ewar;

import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Whose hull shape a ship behind an observer's contact wears (ADR-0133 D5): a hull wears its own; a decoy wears its
 * launcher's, read from the projection this observer holds of it. The one server-side place a decoy is told apart for
 * the silhouette channel; nothing it answers reaches a client.
 */
public final class DecoyShapes {

    private final SpoofProjectionStore store;

    /** @param store every live decoy projection, by observer */
    public DecoyShapes(SpoofProjectionStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * @param observer the observer whose contact it is
     * @param ship the ship behind the contact
     * @return the hull whose shape it wears; empty for a decoy this observer holds no live projection of
     */
    public Optional<ShipKey> shapeOf(ObserverId observer, ShipKey ship) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(ship, "ship");
        if (!DecoyIdentity.isDecoy(ship)) {
            return Optional.of(ship);
        }
        for (SpoofProjection projection : store.of(observer)) {
            if (projection.phantom().equals(ship)) {
                return Optional.of(projection.emittingShip());
            }
        }
        return Optional.empty();
    }
}
