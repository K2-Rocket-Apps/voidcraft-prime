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
    CUSTOM_RULES("Custom rules"),
    /**
     * PURSUE &amp; DESTROY follows its one ship through warp (ADR-0187 D18): on unless her crew switch it off, because
     * a pursuit is the crew's own order to chase one named ship, and a ship that warps away is still that ship.
     */
    WARP_FOLLOW_PURSUIT("Follow a pursuit through warp", true),
    /**
     * ENGAGE ALL follows the target it is fighting through warp (ADR-0187 D18): off unless her crew switch it on,
     * because ENGAGE ALL is an order to fight whatever is here, and going to warp after one of them takes the ship away
     * from the rest, her station and her crew's plan.
     */
    WARP_FOLLOW_ENGAGE("Follow ENGAGE ALL's target through warp", false);

    private final String label;
    private final boolean defaultOn;

    AutomationSwitch(String label) {
        this(label, true);
    }

    AutomationSwitch(String label, boolean defaultOn) {
        this.label = label;
        this.defaultOn = defaultOn;
    }

    /** @return whether a ship nobody has touched has it on */
    public boolean defaultOn() {
        return defaultOn;
    }

    /** @return what the console calls it */
    public String label() {
        return label;
    }
}
