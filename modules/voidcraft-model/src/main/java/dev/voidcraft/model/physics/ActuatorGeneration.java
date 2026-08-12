package dev.voidcraft.model.physics;

/**
 * A counter over the set of actuators a ship has.
 *
 * <p>It moves whenever a thruster is destroyed, repaired, added, or removed. ADR-0002's rule R6
 * rejects a physics result produced under an older generation, because the forces that produced it
 * came from hardware the ship no longer has.
 *
 * @param value the generation, starting at one and only ever increasing
 */
public record ActuatorGeneration(long value) {

    /** The generation a ship's actuator set starts at. */
    public static final ActuatorGeneration INITIAL = new ActuatorGeneration(1L);

    public ActuatorGeneration {
        if (value <= 0L) {
            throw new IllegalArgumentException("actuator generation must be positive, got " + value);
        }
    }

    /**
     * The generation after an actuator set change.
     *
     * @return this generation plus one
     */
    public ActuatorGeneration next() {
        return new ActuatorGeneration(Math.addExact(value, 1L));
    }

    /**
     * Whether this generation is strictly later than another.
     *
     * @param other the generation to compare against
     * @return true when this generation is later
     */
    public boolean isAfter(ActuatorGeneration other) {
        return value > other.value;
    }
}
