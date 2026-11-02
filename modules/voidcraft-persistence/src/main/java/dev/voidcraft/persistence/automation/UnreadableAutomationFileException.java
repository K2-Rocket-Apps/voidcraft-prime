package dev.voidcraft.persistence.automation;

/** Automation bytes are incomplete, malformed, fail their checksum, or come from a newer schema. */
public final class UnreadableAutomationFileException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message what is wrong
     */
    public UnreadableAutomationFileException(String message) {
        super(message);
    }

    /**
     * @param message what is wrong
     * @param cause the underlying failure
     */
    public UnreadableAutomationFileException(String message, Throwable cause) {
        super(message, cause);
    }
}
