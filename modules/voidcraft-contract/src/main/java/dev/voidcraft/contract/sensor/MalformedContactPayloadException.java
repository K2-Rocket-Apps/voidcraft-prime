package dev.voidcraft.contract.sensor;

/**
 * A contact payload could not be decoded.
 *
 * <p>The message names the structural problem — a bad count, a short buffer, an unknown ordinal —
 * and never the value that failed to parse, so an attacker feeding crafted payloads learns only
 * that their bytes were wrong.
 */
public final class MalformedContactPayloadException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MalformedContactPayloadException(String message) {
        super(message);
    }

    public MalformedContactPayloadException(String message, Throwable cause) {
        super(message, cause);
    }
}
