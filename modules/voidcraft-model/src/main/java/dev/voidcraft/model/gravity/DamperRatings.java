package dev.voidcraft.model.gravity;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * The inertial damper a gravity generator carries, by class (Issue #682, ADR-0079 Amendment 2): how hard an
 * acceleration it takes off its crew, and how large a pulse it can take before it saturates.
 *
 * <p>A pulse is measured as the change of velocity it would put on a crew member, in m/s, so the numbers do not
 * depend on anybody's mass. A healthy, fully served damper absorbs any acceleration up to its rating and any pulse up
 * to its headroom; headroom spent on one pulse comes back at {@link #recoveryPermillePerSecond()} of the full pulse
 * capacity a second while the generator is served. Every absorbed metre per second of pulse asks the power network
 * for {@link #transientJoulesPerMetrePerSecond()} joules at once; what is not served is not absorbed.
 *
 * <p>Values are placeholders read from {@code config/voidcraft-collision.properties} ({@code damper.*}); no tuning is
 * claimed. One bound is not a placeholder: {@link #ORDINARY_FLIGHT_FLOOR}. A configuration that rates a damper below
 * it is refused, because ordinary flight must never leak through a healthy damper.
 *
 * @param standardAcceleration the standard class's absorbed acceleration, m/s^2
 * @param capitalAcceleration the capital (and larger) class's absorbed acceleration, m/s^2
 * @param standardPulse the standard class's pulse capacity, m/s of velocity change
 * @param capitalPulse the capital (and larger) class's pulse capacity, m/s of velocity change
 * @param recoveryPermillePerSecond how much of its pulse capacity a served damper recovers a second, thousandths
 * @param transientJoulesPerMetrePerSecond the joules an absorbed metre per second of pulse draws at once
 */
public record DamperRatings(double standardAcceleration, double capitalAcceleration, double standardPulse,
        double capitalPulse, int recoveryPermillePerSecond, long transientJoulesPerMetrePerSecond) {

    /**
     * The least acceleration any damper may be rated for, m/s^2: the hardest acceleration a Helm can get from any hull
     * in the flight tables (the Halcyon's 20.0 m/s^2 up, {@code docs/halcyon.md}; the Tempest's 14.3 forward,
     * {@code docs/uss-tempest.md}; the Endeavour's full key asks 19.6 m/s^2) with a fifth to spare.
     */
    public static final double ORDINARY_FLIGHT_FLOOR = 24.0;
    /** The most acceleration a damper may be rated for, m/s^2. */
    public static final double ACCELERATION_CEILING = 2_000.0;
    /** The largest pulse a damper may be rated for, m/s. */
    public static final double PULSE_CEILING = 1_000.0;
    /** The fastest recovery: the whole capacity in a second. */
    public static final int RECOVERY_CEILING = 1_000;
    /** The largest transient a metre per second of pulse may draw, joules. */
    public static final long TRANSIENT_CEILING = 1_000_000L;

    /** Placeholders: 3 g and a 15 m/s pulse standard, 4 g and 25 m/s capital, a tenth back a second, 2 kJ/(m/s). */
    public static final DamperRatings DEFAULTS = new DamperRatings(30.0, 40.0, 15.0, 25.0, 100, 2_000L);

    public DamperRatings {
        acceleration("standard", standardAcceleration);
        acceleration("capital", capitalAcceleration);
        pulse("standard", standardPulse);
        pulse("capital", capitalPulse);
        if (recoveryPermillePerSecond < 1 || recoveryPermillePerSecond > RECOVERY_CEILING) {
            throw new IllegalArgumentException("damper recovery must be 1.." + RECOVERY_CEILING
                    + " permille a second, got " + recoveryPermillePerSecond);
        }
        if (transientJoulesPerMetrePerSecond < 0 || transientJoulesPerMetrePerSecond > TRANSIENT_CEILING) {
            throw new IllegalArgumentException("damper transient must be 0.." + TRANSIENT_CEILING
                    + " J per m/s, got " + transientJoulesPerMetrePerSecond);
        }
    }

    private static void acceleration(String grade, double value) {
        if (!(value >= ORDINARY_FLIGHT_FLOOR) || value > ACCELERATION_CEILING) {
            throw new IllegalArgumentException("the " + grade + " damper's acceleration must be "
                    + ORDINARY_FLIGHT_FLOOR + ".." + ACCELERATION_CEILING + " m/s^2 (ordinary flight must never "
                    + "leak through a healthy damper), got " + value);
        }
    }

    private static void pulse(String grade, double value) {
        if (!(value > 0.0) || value > PULSE_CEILING) {
            throw new IllegalArgumentException("the " + grade + " damper's pulse must be above 0 and at most "
                    + PULSE_CEILING + " m/s, got " + value);
        }
    }

    /**
     * @param grade a class a gravity generator is built in
     * @return its damper's rated acceleration, m/s^2
     */
    public double accelerationOf(ComponentGrade grade) {
        return capital(grade) ? capitalAcceleration : standardAcceleration;
    }

    /**
     * @param grade a class a gravity generator is built in
     * @return its damper's rated pulse capacity, m/s
     */
    public double pulseOf(ComponentGrade grade) {
        return capital(grade) ? capitalPulse : standardPulse;
    }

    private static boolean capital(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case CAPITAL, SUPERCAPITAL, STRATEGIC -> true;
            case LIGHT, STANDARD -> false;
        };
    }
}
