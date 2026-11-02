package dev.voidcraft.model.automation;

/**
 * The bounds every automation rule and every ship's rule set is held to (ADR-0147 D3). They bound what one ship's
 * rules can cost the server and what one console's projection can carry.
 */
public final class AutomationLimits {

    /** The most rules one ship holds. */
    public static final int MAX_RULES = 32;
    /** The most conditions one rule holds. */
    public static final int MAX_CONDITIONS = 8;
    /** The most actions one rule holds. */
    public static final int MAX_ACTIONS = 6;
    /** The longest rule name. */
    public static final int MAX_NAME = 32;
    /** The longest group name. */
    public static final int MAX_GROUP = 24;
    /** The shortest cooldown, so no rule presses a key every tick. */
    public static final int MIN_COOLDOWN_SECONDS = 1;
    /** The longest cooldown. */
    public static final int MAX_COOLDOWN_SECONDS = 3600;
    /** The most times one rule may fire in a minute before it is stopped as a runaway. */
    public static final int MAX_FIRINGS_PER_MINUTE = 6;

    private AutomationLimits() {
    }

    /**
     * Checks that a name a crew member typed is something every console can draw.
     *
     * @param text the text
     * @param min its shortest length
     * @param max its longest length
     * @param field what it is, for the message
     */
    public static void requireText(String text, int min, int max, String field) {
        if (text.length() < min || text.length() > max) {
            throw new IllegalArgumentException(field + " must be " + min + " to " + max + " characters, got "
                    + text.length());
        }
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            if (c < 0x20 || c > 0x7e) {
                throw new IllegalArgumentException(field + " may hold only printable ASCII");
            }
        }
    }
}
