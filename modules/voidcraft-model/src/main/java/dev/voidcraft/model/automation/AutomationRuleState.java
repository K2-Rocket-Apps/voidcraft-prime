package dev.voidcraft.model.automation;

/** Where one automation rule stands, as the console shows it (ADR-0146 D3). */
public enum AutomationRuleState {

    /** Switched off by the crew, or the ship's custom rules are switched off. */
    DISABLED,
    /** Watching for its trigger. */
    ARMED,
    /** Fired, and carrying out or cooling down from its actions. */
    ACTIVE,
    /** Ready to act but waiting: a crew member holds the console it needs, or the ship is still settling. */
    WAITING,
    /** It tried and could not: the ship refused it, or it fired too often and was stopped. */
    BLOCKED,
    /** Not run while a Fleet Battle holds the ship. */
    SUSPENDED
}
