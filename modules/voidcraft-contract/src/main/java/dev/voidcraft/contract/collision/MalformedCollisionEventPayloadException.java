package dev.voidcraft.contract.collision;

/**
 * A collision event payload could not be decoded (Issue #683, E1). The message names the structural problem and never
 * the value that failed to parse.
 */
public final class MalformedCollisionEventPayloadException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the structural problem
     */
    public MalformedCollisionEventPayloadException(String message) {
        super(message);
    }
}
