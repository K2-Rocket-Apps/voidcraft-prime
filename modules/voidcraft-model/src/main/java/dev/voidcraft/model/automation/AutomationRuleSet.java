package dev.voidcraft.model.automation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's automation: her crew-made rules, in the order the crew put them, and her switches (ADR-0146).
 *
 * <p>Immutable. Every change returns a new set with its {@link #revision()} one higher, which is how two crew
 * members editing at once are kept from overwriting each other: an edit names the revision it was made against and
 * is refused if the set moved on since.
 *
 * @param revision how many changes the set has seen
 * @param rules the rules, in order, at most {@value AutomationLimits#MAX_RULES}, with distinct ids
 * @param switches which existing automations are on
 */
public record AutomationRuleSet(long revision, List<AutomationRule> rules, ShipAutomationSwitches switches) {

    /** A ship nobody has touched. */
    public static final AutomationRuleSet EMPTY = new AutomationRuleSet(0L, List.of(), ShipAutomationSwitches.DEFAULT);

    public AutomationRuleSet {
        rules = List.copyOf(Objects.requireNonNull(rules, "rules"));
        Objects.requireNonNull(switches, "switches");
        if (revision < 0L) {
            throw new IllegalArgumentException("revision must not be negative, got " + revision);
        }
        if (rules.size() > AutomationLimits.MAX_RULES) {
            throw new IllegalArgumentException("a ship holds at most " + AutomationLimits.MAX_RULES + " rules");
        }
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (AutomationRule rule : rules) {
            if (rule.id() <= 0 || !ids.add(rule.id())) {
                throw new IllegalArgumentException("rule ids must be positive and distinct, got " + rule.id());
            }
        }
    }

    /** @return whether this is a ship nobody has touched: no rules and every switch on */
    public boolean isEmpty() {
        return rules.isEmpty() && switches.equals(ShipAutomationSwitches.DEFAULT);
    }

    /**
     * @param id a rule's number
     * @return that rule
     */
    public Optional<AutomationRule> rule(int id) {
        return rules.stream().filter(rule -> rule.id() == id).findFirst();
    }

    /**
     * Saves a rule: a rule with id 0 is added at the end under the next free number, any other replaces the rule of
     * that number where it stands.
     *
     * @param rule the rule
     * @return the new set, empty when the rule names a number no rule has, or the ship is full
     */
    public Optional<AutomationRuleSet> save(AutomationRule rule) {
        Objects.requireNonNull(rule, "rule");
        List<AutomationRule> next = new ArrayList<>(rules);
        if (rule.id() == 0) {
            if (rules.size() >= AutomationLimits.MAX_RULES) {
                return Optional.empty();
            }
            int id = rules.stream().mapToInt(AutomationRule::id).max().orElse(0) + 1;
            next.add(rule.withId(id));
        } else {
            int index = indexOf(rule.id());
            if (index < 0) {
                return Optional.empty();
            }
            next.set(index, rule);
        }
        return Optional.of(new AutomationRuleSet(revision + 1, next, switches));
    }

    /**
     * @param id a rule's number
     * @return the set without it, empty when no rule has that number
     */
    public Optional<AutomationRuleSet> delete(int id) {
        int index = indexOf(id);
        if (index < 0) {
            return Optional.empty();
        }
        List<AutomationRule> next = new ArrayList<>(rules);
        next.remove(index);
        return Optional.of(new AutomationRuleSet(revision + 1, next, switches));
    }

    /**
     * @param id a rule's number
     * @param on whether it is to run
     * @return the set with it switched, empty when no rule has that number
     */
    public Optional<AutomationRuleSet> enable(int id, boolean on) {
        return rule(id).flatMap(rule -> save(rule.withEnabled(on)));
    }

    /**
     * @param id a rule's number
     * @param delta how many places to move it: negative is up the list
     * @return the set with it moved, clamped to the ends; empty when no rule has that number
     */
    public Optional<AutomationRuleSet> move(int id, int delta) {
        int index = indexOf(id);
        if (index < 0) {
            return Optional.empty();
        }
        List<AutomationRule> next = new ArrayList<>(rules);
        AutomationRule moved = next.remove(index);
        next.add(Math.max(0, Math.min(next.size(), index + delta)), moved);
        return Optional.of(new AutomationRuleSet(revision + 1, next, switches));
    }

    /**
     * @param which a switch
     * @param on whether it is to be on
     * @return the set with it set
     */
    public AutomationRuleSet withSwitch(AutomationSwitch which, boolean on) {
        return new AutomationRuleSet(revision + 1, rules, switches.with(which, on));
    }

    private int indexOf(int id) {
        for (int index = 0; index < rules.size(); index++) {
            if (rules.get(index).id() == id) {
                return index;
            }
        }
        return -1;
    }
}
