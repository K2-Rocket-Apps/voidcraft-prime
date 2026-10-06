package dev.voidcraft.contract.space;

/**
 * A sky projection payload could not be decoded.
 *
 * <p>The message names the structural problem and never the value that failed to parse, for the
 * reason {@code MalformedScienceProjectionException} gives.
 */
public final class MalformedSkyProjectionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MalformedSkyProjectionException(String message) {
        super(message);
    }

    public MalformedSkyProjectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
