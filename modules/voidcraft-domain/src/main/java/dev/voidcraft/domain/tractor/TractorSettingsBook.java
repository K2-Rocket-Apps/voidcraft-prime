package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.util.Set;

/**
 * Tractor v2: the ships' kept tractor settings as their store reads and writes them (plan section 1.4). Implemented
 * by {@link TractorSystem}; the store only installs at start and saves what changed.
 */
public interface TractorSettingsBook {

    /**
     * Installs a ship's stored settings at start. Her level and catch list apply at once; each emitter's switches wait
     * for an emitter on that cell, and are kept (and saved again) until one is found.
     *
     * @param ship the ship
     * @param settings what was stored
     */
    void installSettings(ShipKey ship, TractorShipSettings settings);

    /**
     * @param ship the ship
     * @return what she would store now
     */
    TractorShipSettings settingsOf(ShipKey ship);

    /** @return every ship with settings that are not the defaults */
    Set<ShipKey> settingsShips();

    /** @return ships whose settings changed since they were last acknowledged */
    Set<ShipKey> dirtySettings();

    /** @return retired ships whose files are to be deleted */
    Set<ShipKey> retiredSettings();

    /**
     * @param ships ships now stored as {@link #settingsOf} says
     */
    void acknowledgeSettings(Set<ShipKey> ships);

    /**
     * @param ships retired ships whose files are gone
     */
    void acknowledgeRetiredSettings(Set<ShipKey> ships);
}
