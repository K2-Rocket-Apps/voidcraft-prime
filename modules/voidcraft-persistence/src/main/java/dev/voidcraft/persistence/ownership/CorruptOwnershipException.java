package dev.voidcraft.persistence.ownership;

/** A ship file this runtime will not trust. */
public final class CorruptOwnershipException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param detail what was wrong
     */
    public CorruptOwnershipException(String detail) {
        super(detail);
    }
}
