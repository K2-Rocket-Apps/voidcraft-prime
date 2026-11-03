package dev.voidcraft.persistence.hullfield;

/** A stored hull field file that cannot be trusted (ADR-0148 D10): set aside, never overwritten. */
public final class UnreadableHullFieldFileException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    /**
     * @param reason what is wrong with it
     */
    public UnreadableHullFieldFileException(String reason) {
        super(reason);
    }
}
