package dev.voidcraft.persistence.identity;

/**
 * Upgrades one schema version's encoded ship-identity body to the next.
 *
 * <p>{@code ShipIdentityCodec} walks a chain of these from a stored version up to
 * {@link ShipIdentityCodec#CURRENT_VERSION}, one version at a time, so a migration only ever has to
 * know its own predecessor's shape. No production migration exists yet: schema version 1 is the
 * first version this project has ever persisted, so there is nothing older to upgrade from. This
 * interface and the registry that walks it exist so the next schema change is a migration to add,
 * not a decoder to rewrite.
 */
public interface ShipIdentitySchemaMigration {

    /**
     * The version this migration reads.
     *
     * @return the version it upgrades from; it produces {@code fromVersion() + 1}
     */
    int fromVersion();

    /**
     * Upgrades a body encoded at {@link #fromVersion()} to the shape the next version reads.
     *
     * @param body the encoded body, without the outer version field or checksum
     * @return the body re-encoded one version later
     */
    byte[] migrate(byte[] body);
}
