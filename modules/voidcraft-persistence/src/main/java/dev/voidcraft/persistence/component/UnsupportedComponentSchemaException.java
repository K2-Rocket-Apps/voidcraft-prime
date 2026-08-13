package dev.voidcraft.persistence.component;

import java.io.Serial;

/**
 * The persisted component data names a schema version this build cannot read.
 *
 * <p>Thrown for a version newer than {@code ComponentCodec} knows, and for a version older than
 * current with no registered migration path. Both refuse rather than guess.
 */
public final class UnsupportedComponentSchemaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final int foundVersion;
    private final int highestSupportedVersion;

    public UnsupportedComponentSchemaException(int foundVersion, int highestSupportedVersion) {
        super("component schema version " + foundVersion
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
