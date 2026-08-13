package dev.voidcraft.persistence.component;

/**
 * Walks one persisted component schema version forward by one.
 *
 * <p>No production migration exists yet — schema version 1 is the first version this project has
 * persisted for components. The interface exists so the chain-walking mechanism is testable with a
 * synthetic older version, the same shape {@code ShipIdentitySchemaMigration} uses.
 */
public interface ComponentSchemaMigration {

    /**
     * The version this migration reads.
     *
     * @return the version to consume
     */
    int fromVersion();

    /**
     * Transform a body at {@link #fromVersion()} into the next version's body.
     *
     * @param body the older body, without the outer checksum or version field
     * @return the next version's body
     */
    byte[] migrate(byte[] body);
}
