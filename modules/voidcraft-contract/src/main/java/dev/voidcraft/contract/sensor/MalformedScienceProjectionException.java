package dev.voidcraft.contract.sensor;

/**
 * A Science report payload could not be decoded.
 *
 * <p>The message names the structural problem — a bad count, a short buffer, an unknown ordinal —
 * and never the value that failed to parse, so an attacker feeding crafted payloads learns only
 * that their bytes were wrong. Mirrors {@link MalformedContactPayloadException}'s own reasoning.
 */
public final class MalformedScienceProjectionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MalformedScienceProjectionException(String message) {
        super(message);
    }

    public MalformedScienceProjectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
