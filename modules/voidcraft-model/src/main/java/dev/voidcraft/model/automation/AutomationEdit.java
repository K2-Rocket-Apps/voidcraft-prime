package dev.voidcraft.model.automation;

import java.util.Objects;

/**
 * One change a crew member makes at an Automation Console (ADR-0147 D2). It travels as the payload of an
 * {@code automation.request_edit} station command, so the station pipeline decides who may make it.
 *
 * <p>The edits that change the rule list name the revision the console showed: one made against a list that has
 * moved on since is refused rather than overwriting a crew mate's change.
 */
public sealed interface AutomationEdit {

    /**
     * Adds (id 0) or replaces a rule.
     *
     * @param expectedRevision the revision the console showed
     * @param rule the rule
     */
    record SaveRule(long expectedRevision, AutomationRule rule) implements AutomationEdit {
        public SaveRule {
            Objects.requireNonNull(rule, "rule");
        }
    }

    /**
     * Deletes a rule.
     *
     * @param expectedRevision the revision the console showed
     * @param id the rule's number
     */
    record DeleteRule(long expectedRevision, int id) implements AutomationEdit {
    }

    /**
     * Moves a rule up or down the list.
     *
     * @param expectedRevision the revision the console showed
     * @param id the rule's number
     * @param delta how many places, negative is up; -32 to 32
     */
    record MoveRule(long expectedRevision, int id, int delta) implements AutomationEdit {
        public MoveRule {
            if (delta < -AutomationLimits.MAX_RULES || delta > AutomationLimits.MAX_RULES) {
                throw new IllegalArgumentException("delta out of range: " + delta);
            }
        }
    }

    /**
     * Switches a rule on or off. Needs no revision: it changes nothing a crew mate could be editing.
     *
     * @param id the rule's number
     * @param enabled whether it is to run
     */
    record EnableRule(int id, boolean enabled) implements AutomationEdit {
    }

    /**
     * Runs a rule's actions once now, as if it had fired, if its conditions hold.
     *
     * @param id the rule's number
     */
    record RunRule(int id) implements AutomationEdit {
    }

    /**
     * Carries out one action once, now, from the console's Systems page: ENGAGE ALL, the autopilot, point defense.
     * It goes the way a rule's action goes, from a server seat at the console of the role it needs, and is refused or
     * waits for the same reasons.
     *
     * @param action the action
     */
    record RunAction(AutomationAction action) implements AutomationEdit {
        public RunAction {
            Objects.requireNonNull(action, "action");
        }
    }

    /**
     * Sets one of the ship's automation switches.
     *
     * @param which the switch
     * @param on whether it is to be on
     */
    record SetSwitch(AutomationSwitch which, boolean on) implements AutomationEdit {
        public SetSwitch {
            Objects.requireNonNull(which, "which");
        }
    }
}
