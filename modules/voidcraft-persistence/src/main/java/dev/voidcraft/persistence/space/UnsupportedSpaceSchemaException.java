package dev.voidcraft.persistence.space;

import java.io.Serial;

/**
 * The file was written by a newer build than this one.
 *
 * <p>Distinct from {@link CorruptSpaceDataException} because the handling differs: corrupt bytes
 * are a defect, a newer schema is an operator running the wrong jar. Neither is repaired by
 * guessing, and ADR-0008 D7 already fixed the policy — fail the boot loudly, touch nothing.
 */
public class UnsupportedSpaceSchemaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message the version found and the newest this build reads
     */
    public UnsupportedSpaceSchemaException(String message) {
        super(message);
    }
}
