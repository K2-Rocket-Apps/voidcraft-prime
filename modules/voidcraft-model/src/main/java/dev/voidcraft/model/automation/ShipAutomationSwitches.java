package dev.voidcraft.model.automation;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Which of a ship's switchable automations are on (ADR-0147 D5).
 *
 * <p>Kept as the switches her crew set away from their default ({@link AutomationSwitch#defaultOn()}). Every switch
 * before ADR-0187 D18 was on by default, so a file or message written then, which held the switches turned off, reads
 * exactly as it was written.
 *
 * @param changed the switches set away from their default; every other one is at its default
 */
public record ShipAutomationSwitches(Set<AutomationSwitch> changed) {

    /** Everything at its default: a ship nobody has touched. */
    public static final ShipAutomationSwitches DEFAULT = new ShipAutomationSwitches(Set.of());

    public ShipAutomationSwitches {
        Objects.requireNonNull(changed, "changed");
        changed = changed.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(changed));
    }

    /**
     * @param which a switch
     * @return whether it is on
     */
    public boolean on(AutomationSwitch which) {
        return which.defaultOn() != changed.contains(Objects.requireNonNull(which, "which"));
    }

    /**
     * @param which a switch
     * @param on whether it is to be on
     * @return these switches with that one set
     */
    public ShipAutomationSwitches with(AutomationSwitch which, boolean on) {
        Objects.requireNonNull(which, "which");
        EnumSet<AutomationSwitch> next = changed.isEmpty() ? EnumSet.noneOf(AutomationSwitch.class)
                : EnumSet.copyOf(changed);
        if (on == which.defaultOn()) {
            next.remove(which);
        } else {
            next.add(which);
        }
        return new ShipAutomationSwitches(next);
    }
}
