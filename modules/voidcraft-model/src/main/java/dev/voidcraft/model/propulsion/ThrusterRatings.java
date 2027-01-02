package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * What one placed actuator of each family and class is rated for: its thrust and its power draw
 * (Issue #271, ADR-0070).
 *
 * <p>The standard column is exactly what every placed actuator was rated for before classes
 * existed — {@code ThrusterDiscoveryRules} reads its public constants from here, so the numbers a
 * placed block authors and the numbers a tooltip quotes are one set. Thrust is authored into the
 * actuator's extension when the block is discovered; the draw is what
 * {@code PowerAllocationSystem} attaches as the actuator's load.
 *
 * <p>The lift engine is a main engine mounted to hold a hull up, so its classes scale the same
 * way: 0.4 times for light, 16 times for capital.
 */
public final class ThrusterRatings {

    private ThrusterRatings() {
    }

    /** The placeable actuator families. */
    public enum Family {
        /** A maneuvering thruster: answers any demand off its own axis. */
        MANEUVERING_THRUSTER,
        /** A main engine: large thrust inside a 15-degree alignment cone. */
        MAIN_ENGINE,
        /** A lift engine: a main engine's thrust with no cone, for weight support. */
        LIFT_ENGINE,
        /** A swivel engine: two main engines' thrust and draw, through a nozzle that turns (ADR-0197). */
        SWIVEL_ENGINE
    }

    /**
     * The rated thrust of one placed actuator.
     *
     * @param family the family
     * @param grade the class
     * @return newtons
     */
    public static double maxThrustNewtons(Family family, ComponentGrade grade) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(grade, "grade");
        return switch (family) {
            case SWIVEL_ENGINE -> 2.0 * maxThrustNewtons(Family.MAIN_ENGINE, grade);
            case MANEUVERING_THRUSTER -> switch (grade) {
                case LIGHT -> 100_000.0;
                case STANDARD -> 250_000.0;
                case CAPITAL -> 4_000_000.0;
                case SUPERCAPITAL -> 16_000_000.0;
                case STRATEGIC -> 64_000_000.0;
            };
            case MAIN_ENGINE, LIFT_ENGINE -> switch (grade) {
                case LIGHT -> 1_000_000.0;
                case STANDARD -> 2_500_000.0;
                case CAPITAL -> 40_000_000.0;
                case SUPERCAPITAL -> 160_000_000.0;
                case STRATEGIC -> 640_000_000.0;
            };
        };
    }

    /**
     * The draw one operational actuator attaches to its power network, in watts.
     *
     * <p>Standard is the 8 W every actuator drew before Issue #271, whatever its family.
     *
     * @param family the family
     * @param grade the class
     * @return watts
     */
    public static int demandWatts(Family family, ComponentGrade grade) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(grade, "grade");
        if (family == Family.SWIVEL_ENGINE) {
            return 2 * demandWatts(Family.MAIN_ENGINE, grade);
        }
        return switch (grade) {
            case LIGHT -> 4;
            case STANDARD -> 8;
            case CAPITAL -> family == Family.MANEUVERING_THRUSTER ? 32 : 64;
            case SUPERCAPITAL -> family == Family.MANEUVERING_THRUSTER ? 128 : 256;
            case STRATEGIC -> family == Family.MANEUVERING_THRUSTER ? 512 : 1024;
        };
    }
}
