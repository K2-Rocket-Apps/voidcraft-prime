package dev.voidcraft.persistence.repair;

/** Repair task bytes use a schema this runtime cannot safely interpret. */
public final class UnsupportedRepairTaskSchemaException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    public UnsupportedRepairTaskSchemaException(String message) {
        super(message);
    }
}
