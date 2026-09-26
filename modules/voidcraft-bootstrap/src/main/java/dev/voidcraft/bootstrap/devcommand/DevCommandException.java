package dev.voidcraft.bootstrap.devcommand;

/**
 * A developer command was refused by the real authoritative API it called, or by a precondition
 * the dev command suite itself checks (for example "no fixture is installed on that ship").
 *
 * <p>This is not a new fault channel: every catch site reports the exact fault code or reason a
 * domain {@code *Result} already returned. It exists only so the thin Brigadier layer has one
 * unchecked type to catch and turn into {@code sendFailure}, instead of every dev-command method
 * returning a formatted error string that a caller might forget to check.
 */
public final class DevCommandException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DevCommandException(String message) {
        super(message);
    }
}
