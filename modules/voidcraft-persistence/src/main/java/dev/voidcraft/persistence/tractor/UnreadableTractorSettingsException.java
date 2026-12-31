package dev.voidcraft.persistence.tractor;

/** A tractor settings file this build cannot read: damaged, cut short, newer, or naming an unknown constant. */
public final class UnreadableTractorSettingsException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message why
     */
    public UnreadableTractorSettingsException(String message) {
        super(message);
    }

    /**
     * @param message why
     * @param cause what failed
     */
    public UnreadableTractorSettingsException(String message, Throwable cause) {
        super(message, cause);
    }
}
