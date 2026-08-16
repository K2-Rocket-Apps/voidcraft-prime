package dev.voidcraft.application.devcommand;

/**
 * A developer command was refused by the real authoritative API it called, or by a precondition
 * the dev command tooling itself checks (for example "no fixture is installed on that ship").
 *
 * <p>This is the narrow, model-only shape {@link DevCommandGateway} is allowed to throw across the
 * module boundary: {@code voidcraft-adapter-fabric} may depend on {@code voidcraft-application}
 * but not on {@code voidcraft-bootstrap} or {@code voidcraft-domain}, so the exception that crosses
 * that boundary carries only a message, never a domain fault type.
 */
public final class DevCommandGatewayException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DevCommandGatewayException(String message) {
        super(message);
    }
}
