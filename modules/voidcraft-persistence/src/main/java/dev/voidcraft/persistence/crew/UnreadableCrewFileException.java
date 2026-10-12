package dev.voidcraft.persistence.crew;

import java.util.Objects;

/**
 * A crew file could not be read and was moved aside, so a later save cannot overwrite the bytes a compatible
 * build might still recover.
 */
public final class UnreadableCrewFileException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    private final String file;

    /**
     * @param file the name it was set aside under
     * @param cause why it could not be read
     */
    public UnreadableCrewFileException(String file, RuntimeException cause) {
        super(Objects.requireNonNull(cause, "cause").getMessage(), cause);
        this.file = Objects.requireNonNull(file, "file");
    }

    /** @return the name it was set aside under */
    public String file() {
        return file;
    }
}
