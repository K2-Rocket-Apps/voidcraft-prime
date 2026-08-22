package dev.voidcraft.persistence.sensor;

/** Saved knowledge names a schema version this build does not read. */
public final class UnsupportedKnowledgeSchemaException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnsupportedKnowledgeSchemaException(String message) {
        super(message);
    }
}
