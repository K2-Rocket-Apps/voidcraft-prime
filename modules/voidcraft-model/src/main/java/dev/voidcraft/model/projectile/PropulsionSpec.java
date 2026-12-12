package dev.voidcraft.model.projectile;

/**
 * @param maxSpeedMetresPerTick top speed
 * @param accelerationMetresPerTick2 how fast speed ramps toward maxSpeed each tick
 * @param maxTurnMilliDegreesPerTick steering authority, thousandths of a degree per tick
 * @param maxRangeMetres self-destructs (fuse aside) once travelledMetres reaches this
 */
public record PropulsionSpec(
        int maxSpeedMetresPerTick, int accelerationMetresPerTick2, int maxTurnMilliDegreesPerTick, int maxRangeMetres) {

    public PropulsionSpec {
        if (maxSpeedMetresPerTick <= 0) {
            throw new IllegalArgumentException("maxSpeedMetresPerTick must be positive");
        }
        if (accelerationMetresPerTick2 <= 0) {
            throw new IllegalArgumentException("accelerationMetresPerTick2 must be positive");
        }
        if (maxTurnMilliDegreesPerTick <= 0) {
            throw new IllegalArgumentException("maxTurnMilliDegreesPerTick must be positive");
        }
        if (maxRangeMetres <= 0) {
            throw new IllegalArgumentException("maxRangeMetres must be positive");
        }
    }

    /** A torpedo: slower, tighter turns, longer range, unlimited-feeling endurance. */
    public static PropulsionSpec torpedoDefaults() {
        return new PropulsionSpec(8, 1, 3000, 2000);
    }

    /** A siege torpedo's flight (ADR-0174): slower and less agile than a torpedo, longer reach. */
    public static PropulsionSpec siegeTorpedoDefaults() {
        return new PropulsionSpec(7, 1, 2400, 2400);
    }

    /** A strategic torpedo's flight (ADR-0174): the slowest and longest-reaching guided round. */
    public static PropulsionSpec strategicTorpedoDefaults() {
        return new PropulsionSpec(6, 1, 1800, 2800);
    }

    /** A missile: faster, sharper turns, shorter range. */
    public static PropulsionSpec missileDefaults() {
        return new PropulsionSpec(20, 3, 9000, 800);
    }
}
