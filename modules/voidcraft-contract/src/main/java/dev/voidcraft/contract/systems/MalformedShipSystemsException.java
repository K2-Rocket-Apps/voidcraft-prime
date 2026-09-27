package dev.voidcraft.contract.systems;

/**
 * A ship systems payload that is not a valid projection.
 *
 * <p>Carries a generic message and never the value that failed to parse, for the reason
 * {@code MalformedScienceProjectionException} gives: a peer feeding crafted bytes learns only that
 * they were wrong.
 */
public final class MalformedShipSystemsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MalformedShipSystemsException(String message, Throwable cause) {
        super(message, cause);
    }
}
