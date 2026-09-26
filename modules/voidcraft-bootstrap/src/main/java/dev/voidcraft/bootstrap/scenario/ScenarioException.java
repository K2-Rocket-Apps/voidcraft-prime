package dev.voidcraft.bootstrap.scenario;

/**
 * A scenario step that cannot go on, with a message fit to show the developer who started it.
 *
 * <p>Thrown from a step's action; the run turns it into {@link ScenarioLifecycle#FAILED} with the
 * message as the diagnostic, and leaves the battlefield standing for inspection.
 */
public final class ScenarioException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ScenarioException(String message) {
        super(message);
    }

    public ScenarioException(String message, Throwable cause) {
        super(message, cause);
    }
}
