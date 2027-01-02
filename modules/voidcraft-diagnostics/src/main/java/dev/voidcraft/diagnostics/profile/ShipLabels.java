package dev.voidcraft.diagnostics.profile;

import dev.voidcraft.model.ship.ShipHandle;
import java.util.Collection;
import java.util.List;

/** Where a frame's ship names come from: the engine's label of a ship, asked only when a frame is published. */
public interface ShipLabels {
    ShipLabels NONE = ship -> "";

    /** @return the engine's label of the ship, or empty or null when she has none */
    String slug(ShipHandle ship);

    /** @return every scenario id, so a scenario build's label loses its scenario part whole */
    default Collection<String> scenarios() {
        return List.of();
    }
}
