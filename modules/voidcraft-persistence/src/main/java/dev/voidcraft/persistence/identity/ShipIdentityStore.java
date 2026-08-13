package dev.voidcraft.persistence.identity;

/**
 * Where a {@link ShipIdentitySnapshot} durably lives between server runs.
 *
 * <p>An interface rather than a single implementation because this module names no Minecraft or
 * Valkyrien Skies type: {@link FileShipIdentityStore} is a complete, engine-agnostic implementation
 * over a plain file, and a caller that needs the snapshot located inside a Minecraft world save
 * directory only has to supply that path, not a different storage mechanism.
 */
public interface ShipIdentityStore {

    /**
     * The last saved snapshot, or {@link ShipIdentitySnapshot#EMPTY} if nothing has been saved yet.
     *
     * @return the persisted snapshot
     * @throws CorruptShipIdentityDataException the stored data exists but cannot be read honestly
     * @throws UnsupportedSchemaVersionException the stored data names a schema version this build
     *     cannot read
     */
    ShipIdentitySnapshot load();

    /**
     * Durably replaces the persisted snapshot.
     *
     * @param snapshot the snapshot to persist
     */
    void save(ShipIdentitySnapshot snapshot);
}
