package dev.voidcraft.model.automation;

/**
 * IF: one reading of the ship's own published state (ADR-0146 D4). Each is an O(1) read of a view a system already
 * publishes for its consoles; nothing here scans the ship or reads another ship's truth.
 */
public enum AutomationConditionKind {

    /** The weakest raised shield face's charge, as a share of its capacity. */
    LOWEST_SHIELD_PERCENT("weakest shield face", AutomationValue.PERCENT, true),
    /** Whether any shield face is collapsed. */
    ANY_SHIELD_FACE_DOWN("a shield face is down", AutomationValue.BOOLEAN, false),
    /** Whether the shields are raised. */
    SHIELDS_RAISED("shields are raised", AutomationValue.BOOLEAN, false),
    /** The ship's one condition level. */
    SHIP_CONDITION("ship condition", AutomationValue.ALERT_LEVEL, true),
    /** Whether an alert of a kind is active: {@code IS} for active, {@code IS_NOT} for not. */
    ALERT_ACTIVE("alert", AutomationValue.ALERT_KIND, false),
    /** The ship's authoritative combat status. */
    COMBAT_STATUS("combat status", AutomationValue.COMBAT_STATUS, false),
    /** The autopilot's mode. */
    AUTOPILOT_MODE("autopilot mode", AutomationValue.AUTOPILOT_MODE, false),
    /** Whether ENGAGE ALL is fighting. */
    ENGAGE_ALL_RUNNING("ENGAGE ALL is running", AutomationValue.BOOLEAN, false),
    /** Whether return fire is answering an attacker. */
    RETURN_FIRE_ANSWERING("return fire is answering", AutomationValue.BOOLEAN, false),
    /** Whether any compartment is breached. */
    ANY_COMPARTMENT_BREACHED("a compartment is breached", AutomationValue.BOOLEAN, false),
    /** The lowest compartment pressure, as a share of one standard atmosphere. */
    LOWEST_PRESSURE_PERCENT("lowest compartment pressure", AutomationValue.PERCENT, true),
    /** The lowest compartment oxygen fraction, in percent. */
    LOWEST_OXYGEN_PERCENT("lowest compartment oxygen", AutomationValue.PERCENT, true),
    /** The worst reactor thermal alarm. */
    REACTOR_ALARM("worst reactor alarm", AutomationValue.THERMAL_LEVEL, true),
    /** The Helm's throttle lever. */
    THROTTLE_PERCENT("throttle", AutomationValue.PERCENT, true),
    /** Whether another ship's fire hit her in the last ten seconds. */
    HIT_RECENTLY("hit in the last 10 s", AutomationValue.BOOLEAN, false);

    private final String reading;
    private final AutomationValue value;
    private final boolean ordered;

    AutomationConditionKind(String reading, AutomationValue value, boolean ordered) {
        this.reading = reading;
        this.value = value;
        this.ordered = ordered;
    }

    /** @return what its value may hold */
    public AutomationValue value() {
        return value;
    }

    /** @return whether an ordered comparison (below, at least, ...) makes sense for it */
    public boolean ordered() {
        return ordered;
    }

    /** @return what a player reads for the reading itself */
    public String reading() {
        return reading;
    }

    /**
     * @param comparison how it compares
     * @param argument its value
     * @return the condition in words
     */
    public String describe(AutomationComparison comparison, int argument) {
        if (value == AutomationValue.BOOLEAN) {
            boolean holds = (argument == 1) == (comparison == AutomationComparison.IS);
            return holds ? reading : "not (" + reading + ")";
        }
        if (this == ALERT_ACTIVE) {
            return "the " + value.label(argument) + " alert " + (comparison == AutomationComparison.IS
                    ? "is active" : "is not active");
        }
        return reading + " " + comparison.words() + " " + value.label(argument);
    }
}
