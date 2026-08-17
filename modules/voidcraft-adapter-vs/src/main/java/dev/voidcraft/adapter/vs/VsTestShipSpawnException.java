package dev.voidcraft.adapter.vs;

/**
 * A developer test ship could not be created, with a reason a developer can act on.
 *
 * <p>Unchecked, and deliberately not a {@code ShipFault}: the Ship API's fault codes describe what
 * an authoritative gameplay caller is allowed to observe about a ship that already exists.
 * "The seven-by-seven plate you asked me to build would have overwritten your house" is not one of
 * those, and minting production fault codes for a developer-only fixture would put dev tooling in
 * the model every gameplay system reads.
 *
 * <p>Names no Valkyrien Skies or Minecraft type, so a caller — including a unit test — can throw
 * and catch it without a game runtime.
 */
public final class VsTestShipSpawnException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Builds a refusal.
     *
     * @param message what stopped the spawn, phrased for the developer who typed the command
     */
    public VsTestShipSpawnException(String message) {
        super(message);
    }

    /**
     * Builds a refusal that something else caused.
     *
     * @param message what stopped the spawn, phrased for the developer who typed the command
     * @param cause the failure underneath it, kept so the server log carries a stack trace even
     *     though the chat reply carries only the message
     */
    public VsTestShipSpawnException(String message, Throwable cause) {
        super(message, cause);
    }
}
