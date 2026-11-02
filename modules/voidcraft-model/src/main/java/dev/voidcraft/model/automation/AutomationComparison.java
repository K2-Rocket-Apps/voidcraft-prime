package dev.voidcraft.model.automation;

/** How a condition compares its reading with its value: a fixed set, never an expression. */
public enum AutomationComparison {

    /** Strictly below. */
    BELOW("below", true),
    /** Below or equal. */
    AT_MOST("at most", true),
    /** Equal. */
    IS("is", false),
    /** Not equal. */
    IS_NOT("is not", false),
    /** Above or equal. */
    AT_LEAST("at least", true),
    /** Strictly above. */
    ABOVE("above", true);

    private final String words;
    private final boolean ordered;

    AutomationComparison(String words, boolean ordered) {
        this.words = words;
        this.ordered = ordered;
    }

    /** @return what a player reads */
    public String words() {
        return words;
    }

    /** @return whether it needs an ordered reading, so a choice such as a status cannot use it */
    public boolean ordered() {
        return ordered;
    }

    /**
     * @param reading what the ship reads now
     * @param value the condition's value
     * @return whether the condition holds
     */
    public boolean test(int reading, int value) {
        return switch (this) {
            case BELOW -> reading < value;
            case AT_MOST -> reading <= value;
            case IS -> reading == value;
            case IS_NOT -> reading != value;
            case AT_LEAST -> reading >= value;
            case ABOVE -> reading > value;
        };
    }
}
