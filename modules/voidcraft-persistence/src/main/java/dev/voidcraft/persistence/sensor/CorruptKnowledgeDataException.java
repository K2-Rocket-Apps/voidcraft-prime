package dev.voidcraft.persistence.sensor;

/** Saved knowledge failed its checksum or could not be parsed. */
public final class CorruptKnowledgeDataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CorruptKnowledgeDataException(String message) {
        super(message);
    }

    public CorruptKnowledgeDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
