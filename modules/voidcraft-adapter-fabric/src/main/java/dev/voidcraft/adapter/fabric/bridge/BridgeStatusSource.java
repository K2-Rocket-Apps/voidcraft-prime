package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenCameraStatus;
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
     * The bounded external-view instrument status for one ship.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship has never been stepped
     */
    Optional<int[]> viewportStatus(ShipKey ship);

    /**
     * Resolves the selected exterior camera for one physical viewscreen.
     *
     * <p>The block entity first resolves its own ship and ship-local cell through
     * {@code StationGateway.siteOfPlacedBlock}; this callback then only searches that ship's
     * server-authoritative camera index. A client never supplies or resolves this relationship.
     *
     * @param ship owning viewscreen ship
     * @param viewscreenCell viewscreen's ship-local cell
     * @param linkedCamera component key persisted by the viewscreen, or zero before first bind
     * @return current camera link and signal state
     */
    ViewscreenCameraStatus viewscreenStatus(ShipKey ship, BlockCell viewscreenCell, long linkedCamera);
}
