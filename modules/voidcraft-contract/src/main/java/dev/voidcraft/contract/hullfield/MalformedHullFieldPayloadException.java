package dev.voidcraft.contract.hullfield;

/**
 * A hull field payload could not be decoded (ADR-0148). The message names the structural problem and never the value
 * that failed to parse.
 */
public final class MalformedHullFieldPayloadException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the structural problem
     */
    public MalformedHullFieldPayloadException(String message) {
        super(message);
    }
}
