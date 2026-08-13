package dev.voidcraft.persistence.identity;

import java.io.Serial;

/**
 * The persisted ship identity data names a schema version this build cannot read.
 *
 * <p>Thrown for a version newer than {@code ShipIdentityCodec} knows, and for a version older than
 * current with no registered migration path to it. Both are the same failure from a caller's point
 * of view: the data cannot be turned into a {@link ShipIdentitySnapshot} honestly, so it must refuse
 * rather than guess. This is what the architecture invariant "unknown/newer versions fail safely
 * without silent loss" means in code — the caller sees a named, distinguishable exception instead of
 * an empty snapshot that looks like a fresh server.
 */
public final class UnsupportedSchemaVersionException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final int foundVersion;
    private final int highestSupportedVersion;

    public UnsupportedSchemaVersionException(int foundVersion, int highestSupportedVersion) {
        super("ship identity schema version " + foundVersion
                + " is not supported; this build reads up to version " + highestSupportedVersion);
        this.foundVersion = foundVersion;
        this.highestSupportedVersion = highestSupportedVersion;
    }

    /**
     * The version recorded in the data that could not be read.
     *
     * @return the unsupported version
     */
    public int foundVersion() {
        return foundVersion;
    }

    /**
     * The newest version this build can decode.
     *
     * @return the highest supported version
     */
    public int highestSupportedVersion() {
        return highestSupportedVersion;
    }
}
