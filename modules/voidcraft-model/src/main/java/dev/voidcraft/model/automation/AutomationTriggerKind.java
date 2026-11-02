package dev.voidcraft.model.automation;

/**
 * WHEN an automation rule fires (ADR-0146 D4): an edge in state the ship already publishes, a timer, or a crew
 * member's RUN key. Every trigger is detected on the server from last tick's committed state; none of them is a new
 * event a system had to start raising for automation's sake.
 */
public enum AutomationTriggerKind {

    /** The rule's conditions become true, having been false. */
    CONDITIONS_MET("its conditions become true", AutomationValue.NONE),
    /** A ship alert of the chosen kind is raised (or raised again). */
    ALERT_RAISED("the %s alert is raised", AutomationValue.ALERT_KIND),
    /** The ship's condition rises to the chosen level or worse. */
    CONDITION_AT_LEAST("ship condition reaches %s", AutomationValue.ALERT_LEVEL),
    /** The ship's authoritative combat status becomes the chosen one. */
    COMBAT_STATUS_BECOMES("combat status becomes %s", AutomationValue.COMBAT_STATUS),
    /** A shield face collapses. */
    SHIELD_FACE_COLLAPSED("a shield face collapses", AutomationValue.NONE),
    /** The ship is hit by another ship's fire. */
    SHIP_HIT("the ship is hit", AutomationValue.NONE),
    /** The autopilot lets go of its order, for any reason. */
    AUTOPILOT_RELEASED("the autopilot lets go", AutomationValue.NONE),
    /** ENGAGE ALL stops fighting, for any reason. */
    ENGAGE_ALL_ENDED("ENGAGE ALL ends", AutomationValue.NONE),
    /** Every so many seconds. */
    EVERY_SECONDS("every %s", AutomationValue.SECONDS),
    /** Only when a crew member presses RUN at an Automation Console. */
    MANUAL("RUN is pressed", AutomationValue.NONE);

    private final String phrase;
    private final AutomationValue value;

    AutomationTriggerKind(String phrase, AutomationValue value) {
        this.phrase = phrase;
        this.value = value;
    }

    /** @return what its argument may hold */
    public AutomationValue value() {
        return value;
    }

    /**
     * @param argument the trigger's argument
     * @return the words after "When"
     */
    public String describe(int argument) {
        return value == AutomationValue.NONE ? phrase : String.format(java.util.Locale.ROOT, phrase,
                value.label(argument));
    }
}
