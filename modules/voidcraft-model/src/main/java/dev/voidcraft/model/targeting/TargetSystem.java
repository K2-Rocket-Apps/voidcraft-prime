package dev.voidcraft.model.targeting;

import dev.voidcraft.model.sensor.SubsystemClass;
import java.util.EnumSet;
import java.util.Set;

/**
 * A core system a gunner may aim at with one key (plan 3.4): the families ADR-0121 judges a ship by, and the two a
 * gunner wants down first. Each names the disclosed subsystem classes it covers. Anything else (point defense, doors,
 * life support, conduit) is aimed at as a single subsystem.
 *
 * <p>The ordinal travels, so the order is a wire format: never reordered.
 */
public enum TargetSystem {

    /** Weapon mounts and launchers. */
    WEAPONS(EnumSet.of(SubsystemClass.WEAPON, SubsystemClass.LAUNCHER)),

    /** Shield emitters. */
    SHIELDS(EnumSet.of(SubsystemClass.SHIELD_EMITTER)),

    /** Engines and thrusters. */
    PROPULSION(EnumSet.of(SubsystemClass.PROPULSION)),

    /** Generators, reactor cores and storage: distribution cabling is excluded. */
    POWER(EnumSet.of(SubsystemClass.POWER_PLANT, SubsystemClass.POWER_STORAGE)),

    /** Sensor arrays. */
    SENSORS(EnumSet.of(SubsystemClass.SENSOR));

    private final Set<SubsystemClass> classes;

    TargetSystem(EnumSet<SubsystemClass> classes) {
        this.classes = java.util.Collections.unmodifiableSet(classes);
    }

    /** @return the disclosed classes this system covers */
    public Set<SubsystemClass> classes() {
        return classes;
    }

    /**
     * @param subsystemClass a disclosed class
     * @return whether this system covers it
     */
    public boolean covers(SubsystemClass subsystemClass) {
        return classes.contains(subsystemClass);
    }
}
