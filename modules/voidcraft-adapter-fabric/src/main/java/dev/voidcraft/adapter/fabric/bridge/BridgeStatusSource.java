package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;

/**
 * The read-only status callback {@code voidcraft-bootstrap} supplies at server start.
 *
 * <p>This module may depend only on {@code voidcraft-model}, {@code voidcraft-contract}, and
 * {@code voidcraft-application} (ADR-0002 Decision D1): it cannot call a
 * {@code voidcraft-replication} projector or a {@code voidcraft-domain} system directly. Reading
 * status is therefore a callback the composition root implements — the same shape
 * {@link dev.voidcraft.application.station.StationGateway} uses for mutation, applied to reads.
 * Every method returns already-encoded, already-bounded integers; nothing here decodes a domain
 * type.
 *
 * <p>Encoded layouts are named by the {@code *_STATUS_*} index constants on the block-entity
 * classes that consume them, not here, so the encoding lives next to its one reader.
 */
public interface BridgeStatusSource {

    /**
     * Engineering's station status for one ship, encoded per
     * {@code BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE}.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship has never been stepped
     */
    Optional<int[]> engineeringStatus(ShipKey ship);

    /**
     * The component this ship's Engineering console currently controls.
     *
     * <p>A first vertical slice controls one reactor per ship rather than offering a
     * multi-reactor selection UI; this is that reactor's identity.
     *
     * @param ship the ship
     * @return the component key value, empty when the ship has no reactor
     */
    Optional<Long> primaryReactorComponentKey(ShipKey ship);

    /**
     * Helm's station status for one ship, encoded per
     * {@code BridgeStationBlockEntity.HELM_STATUS_SIZE}.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship has never been stepped
     */
    Optional<int[]> helmStatus(ShipKey ship);

    /**
     * Tactical's station status for one ship, encoded per
     * {@code BridgeStationBlockEntity.TACTICAL_STATUS_SIZE}.
     *
     * <p>Two fields: that the console has a ship to read at all, and that ship's alert level.
     * Everything else a Tactical seat sees is published to the seat rather than to the hull —
     * see {@code TacticalConsoleMenu}.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship's condition cannot be read
     */
    Optional<int[]> tacticalStatus(ShipKey ship);

    /**
     * The bounded external-view instrument status for one ship.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship has never been stepped
     */
    Optional<int[]> viewportStatus(ShipKey ship);
}
