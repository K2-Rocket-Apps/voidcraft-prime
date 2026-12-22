package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import java.util.Set;

/**
 * The engine's own names for ships: the number its clients know a ship by, and the label it keeps for her.
 *
 * <p>A {@link ShipKey} is never told to a client, and today a client's copy of a ship is the engine's, so a packet
 * about a ship carries the engine's number. These ids mean nothing to gameplay, and nothing may be saved under one.
 * An engine whose clients knew ships by Voidcraft's own key would need none of this.
 */
public interface EngineShipIds {

    /**
     * @param ship the Voidcraft key
     * @return the engine's id for her, empty when she is not tracked
     */
    Optional<Long> engineIdFor(ShipKey ship);

    /**
     * @param engineId an engine id
     * @return the handle of the ship behind it, when it is tracked
     */
    Optional<ShipHandle> handleForEngineId(long engineId);

    /**
     * @param engineId an engine id
     * @return the ship key bound to it, when it is tracked
     */
    Optional<ShipKey> shipKeyForEngine(long engineId);

    /** @return every engine id the world has, loaded or not, a ship assembled a moment ago included */
    Set<Long> knownEngineIds();

    /**
     * The label the engine keeps for a loaded ship. Read only: other systems find ships by it (ADR-0111, ADR-0141).
     *
     * @param ship the Voidcraft key
     * @return the label, empty when the ship is not loaded or has none
     */
    Optional<String> nameOf(ShipKey ship);
}
