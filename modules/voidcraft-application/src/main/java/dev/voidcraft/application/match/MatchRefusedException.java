package dev.voidcraft.application.match;

/** A match request the runtime refused, with the reason in words an operator can act on. */
public final class MatchRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message why
     */
    public MatchRefusedException(String message) {
        super(message);
    }
}
