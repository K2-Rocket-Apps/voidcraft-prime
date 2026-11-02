package dev.voidcraft.model.automation;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Which of a ship's switchable automations are on (ADR-0147 D5).
 *
 * @param off the switches turned off; every other one is on
 */
public record ShipAutomationSwitches(Set<AutomationSwitch> off) {

    /** Everything on: a ship nobody has touched. */
    public static final ShipAutomationSwitches DEFAULT = new ShipAutomationSwitches(Set.of());

    public ShipAutomationSwitches {
        Objects.requireNonNull(off, "off");
        off = off.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(off));
    }

    /**
     * @param which a switch
     * @return whether it is on
     */
    public boolean on(AutomationSwitch which) {
        return !off.contains(Objects.requireNonNull(which, "which"));
    }

    /**
     * @param which a switch
     * @param on whether it is to be on
     * @return these switches with that one set
     */
    public ShipAutomationSwitches with(AutomationSwitch which, boolean on) {
        Objects.requireNonNull(which, "which");
        EnumSet<AutomationSwitch> next = off.isEmpty() ? EnumSet.noneOf(AutomationSwitch.class) : EnumSet.copyOf(off);
        if (on) {
            next.remove(which);
        } else {
            next.add(which);
        }
        return new ShipAutomationSwitches(next);
    }
}
