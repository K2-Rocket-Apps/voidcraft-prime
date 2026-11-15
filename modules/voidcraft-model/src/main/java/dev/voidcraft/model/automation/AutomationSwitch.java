package dev.voidcraft.model.automation;

/**
 * The per-ship switches the Automation Console sets for automations that already existed (ADR-0147 D5). Each is on
 * by default, so a ship nobody has touched behaves exactly as before.
 */
public enum AutomationSwitch {

    /** RETURN FIRE (ADR-0106): she answers whoever shoots at her. Never in a Fleet Battle, whatever this says. */
    RETURN_FIRE("Return fire"),
    /** The course keeper (ADR-0091): a course flies on after its pilot stands up. */
    COURSE_KEEPER("Course keeper"),
    /** The ship's own crew-made rules. */
    CUSTOM_RULES("Custom rules");

    private final String label;

    AutomationSwitch(String label) {
        this.label = label;
    }

    /** @return what the console calls it */
    public String label() {
        return label;
    }
}
