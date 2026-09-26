package dev.voidcraft.application.scenario;

/** A staging operation the world refused, with a message fit to show the person who asked. */
public final class ScenarioStageException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ScenarioStageException(String message) {
        super(message);
    }

    public ScenarioStageException(String message, Throwable cause) {
        super(message, cause);
    }
}
