package dev.voidcraft.model.automation;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * One crew-made automation rule (ADR-0146): WHEN a trigger, IF its conditions hold, THEN its actions, in order.
 *
 * <p>Every bound is checked here, so a rule that exists is a rule the engine may run: a name a console can draw, at
 * most {@value AutomationLimits#MAX_CONDITIONS} conditions and {@value AutomationLimits#MAX_ACTIONS} actions, and a
 * cooldown of at least one second, so no rule can press a key every tick.
 *
 * @param id the rule's number on its ship, positive; 0 only in a save that asks for a new rule
 * @param name what the crew calls it
 * @param group the group it is filed under, empty for none
 * @param enabled whether it runs
 * @param trigger when it fires
 * @param matchAll true when every condition must hold, false when any one may
 * @param conditions what must hold when it fires
 * @param actions what it does, in order; at least one
 * @param cooldownSeconds how long after it fired before it may fire again
 */
public record AutomationRule(
        int id,
        String name,
        String group,
        boolean enabled,
        AutomationTrigger trigger,
        boolean matchAll,
        List<AutomationCondition> conditions,
        List<AutomationAction> actions,
        int cooldownSeconds) {

    public AutomationRule {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(trigger, "trigger");
        conditions = List.copyOf(Objects.requireNonNull(conditions, "conditions"));
        actions = List.copyOf(Objects.requireNonNull(actions, "actions"));
        if (id < 0) {
            throw new IllegalArgumentException("rule id must not be negative, got " + id);
        }
        name = name.strip();
        group = group.strip();
        AutomationLimits.requireText(name, 1, AutomationLimits.MAX_NAME, "name");
        AutomationLimits.requireText(group, 0, AutomationLimits.MAX_GROUP, "group");
        if (conditions.size() > AutomationLimits.MAX_CONDITIONS) {
            throw new IllegalArgumentException("a rule holds at most " + AutomationLimits.MAX_CONDITIONS
                    + " conditions, got " + conditions.size());
        }
        if (actions.isEmpty() || actions.size() > AutomationLimits.MAX_ACTIONS) {
            throw new IllegalArgumentException("a rule holds 1 to " + AutomationLimits.MAX_ACTIONS
                    + " actions, got " + actions.size());
        }
        if (trigger.kind() == AutomationTriggerKind.CONDITIONS_MET && conditions.isEmpty()) {
            throw new IllegalArgumentException("a rule that fires when its conditions become true needs a condition");
        }
        if (cooldownSeconds < AutomationLimits.MIN_COOLDOWN_SECONDS
                || cooldownSeconds > AutomationLimits.MAX_COOLDOWN_SECONDS) {
            throw new IllegalArgumentException("cooldown must be " + AutomationLimits.MIN_COOLDOWN_SECONDS + " to "
                    + AutomationLimits.MAX_COOLDOWN_SECONDS + " s, got " + cooldownSeconds);
        }
    }

    /**
     * @param newId the number to give it
     * @return this rule with that number
     */
    public AutomationRule withId(int newId) {
        return new AutomationRule(newId, name, group, enabled, trigger, matchAll, conditions, actions,
                cooldownSeconds);
    }

    /**
     * @param on whether it runs
     * @return this rule switched on or off
     */
    public AutomationRule withEnabled(boolean on) {
        return new AutomationRule(id, name, group, on, trigger, matchAll, conditions, actions, cooldownSeconds);
    }

    /**
     * The rule as one sentence, which is what the console shows under its name.
     *
     * @return for example "When a shield face collapses, if ship condition at least warning, set power pips: shields
     *     8 pips."
     */
    public String describe() {
        StringBuilder text = new StringBuilder("When ").append(trigger.describe());
        if (!conditions.isEmpty()) {
            text.append(", if ").append(conditions.stream().map(AutomationCondition::describe)
                    .collect(Collectors.joining(matchAll ? " and " : " or ")));
        }
        text.append(", ").append(actions.stream().map(AutomationAction::describe)
                .collect(Collectors.joining(", then "))).append('.');
        return text.toString();
    }
}
