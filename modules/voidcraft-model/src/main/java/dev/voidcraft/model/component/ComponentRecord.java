package dev.voidcraft.model.component;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * An immutable snapshot of one component's core state.
 *
 * <p>System-specific state lives on {@link #extension()} and is typed by the component's own
 * schema; this record never holds a blob. Capabilities are not stored here — they belong to the
 * type descriptor in the catalog, so a later catalog change cannot desynchronise a live record
 * from the type it was registered as.
 *
 * @param key the stable identity
 * @param ship the ship that owns this component
 * @param typeId the registered type
 * @param origin whether identity came from physical discovery or explicit registration
 * @param placement ship-local cell and forward axis
 * @param health remaining and maximum integrity
 * @param operatingState whether the component can currently function
 * @param revision the optimistic-concurrency version; advances on every successful mutation
 * @param extension type-owned extra state, empty when the type has none
 * @param changedAt the tick the live record last changed
 * @param lastCause why it last changed
 * @param grade the size class it was built in (Issue #271); {@link ComponentGrade#STANDARD} for
 *     every component that predates classes. Part of the component's identity as much as its type
 *     is: {@code ComponentRegistry} carries it unchanged through every update path, and discovery
 *     treats a different grade at the same cell as a different component
 */
public record ComponentRecord(
        ComponentKey key,
        ShipKey ship,
        ComponentTypeId typeId,
        ComponentOrigin origin,
        ComponentPlacement placement,
        ComponentHealth health,
        ComponentOperatingState operatingState,
        ComponentRevision revision,
        Optional<ComponentExtension> extension,
        TickStamp changedAt,
        ComponentCause lastCause,
        ComponentGrade grade) {

    public ComponentRecord {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(operatingState, "operatingState");
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(extension, "extension");
        Objects.requireNonNull(changedAt, "changedAt");
        Objects.requireNonNull(lastCause, "lastCause");
        Objects.requireNonNull(grade, "grade");
        requireConsistent(health, operatingState);
        if (extension.isPresent()) {
            ComponentExtension payload = extension.get();
            if (!payload.typeId().equals(typeId)) {
                throw new IllegalArgumentException(
                        "extension type " + payload.typeId() + " does not match component type " + typeId);
            }
            if (payload.schemaVersion() < 1) {
                throw new IllegalArgumentException(
                        "extension schema version must be positive, got " + payload.schemaVersion());
            }
        }
    }

    /**
     * A {@link ComponentGrade#STANDARD} record: the shape every record had before Issue #271, kept
     * so the call sites that predate classes read exactly as they did.
     *
     * @param key the stable identity
     * @param ship the ship that owns this component
     * @param typeId the registered type
     * @param origin whether identity came from physical discovery or explicit registration
     * @param placement ship-local cell and forward axis
     * @param health remaining and maximum integrity
     * @param operatingState whether the component can currently function
     * @param revision the optimistic-concurrency version
     * @param extension type-owned extra state, empty when the type has none
     * @param changedAt the tick the live record last changed
     * @param lastCause why it last changed
     */
    public ComponentRecord(
            ComponentKey key,
            ShipKey ship,
            ComponentTypeId typeId,
            ComponentOrigin origin,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            ComponentRevision revision,
            Optional<ComponentExtension> extension,
            TickStamp changedAt,
            ComponentCause lastCause) {
        this(key, ship, typeId, origin, placement, health, operatingState, revision, extension,
                changedAt, lastCause, ComponentGrade.STANDARD);
    }

    /**
     * Health and operating state must agree on destruction and on remaining integrity.
     *
     * @param health the integrity pair
     * @param operatingState the operating state
     */
    public static void requireConsistent(ComponentHealth health, ComponentOperatingState operatingState) {
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(operatingState, "operatingState");
        if (operatingState == ComponentOperatingState.DESTROYED && health.isIntact()) {
            throw new IllegalArgumentException("DESTROYED requires zero remaining health, got " + health);
        }
        if (operatingState == ComponentOperatingState.DISCONNECTED && !health.isIntact()) {
            throw new IllegalArgumentException("DISCONNECTED requires remaining health, got " + health);
        }
        if (operatingState == ComponentOperatingState.OPERATIONAL && !health.isIntact()) {
            throw new IllegalArgumentException("OPERATIONAL requires remaining health, got " + health);
        }
        if (operatingState == ComponentOperatingState.DEGRADED && !health.isIntact()) {
            throw new IllegalArgumentException("DEGRADED requires remaining health, got " + health);
        }
    }
}
