package dev.voidcraft.model.helm;

import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.function.ToDoubleFunction;

/**
 * How a ship on swivel engines is flown in space (ADR-0197): she goes where she is pointed.
 *
 * <p>{@link FlightController}'s stick asks for acceleration, so a hull turned under way keeps sliding the old way
 * until her pilot works the slide off by hand. Here the stick asks for a <i>velocity</i> on the ship's own axes. A
 * turn leaves her moving across the new heading, that is not what the stick asks for, and the engines are told to take
 * it off. Turning is asked for as a rate, and the rate depends on how heavy she is.
 *
 * <p>It only asks. {@code SwivelAim} and {@code ControlAllocator} decide what her engines can give, so a ship with
 * engines shot away answers the same stick more slowly. Used for the prototype Endeavour alone.
 */
public final class SwivelFlight {

    /** Full ahead at full throttle, metres a second. Also the most asked for along any other axis, times its share. */
    public static final double CRUISE_METRES_PER_SECOND = 100.0;
    /** How much of it is asked for astern, sideways, up and down. */
    static final double OTHER_WAYS = 0.5;
    /** How quickly a wrong velocity is asked away, per second, until the engines' limit caps it. */
    static final double VELOCITY_GAIN = 1.2;
    /** How much of what her engines give is asked for; the rest is kept for turning her. */
    static final double PUSH_SHARE = 0.7;
    /** The share of it kept for going ahead or astern while she is sliding. */
    static final double ALONG_SHARE = 0.5;
    /** How quickly a wrong turn rate is asked away, per second. */
    static final double RATE_GAIN = 3.0;
    /** The mass whose ship turns at {@link #TURN_AT_MASS}: the Endeavour's. */
    static final double REFERENCE_MASS_KG = 2_500_000.0;
    /** Her turn rate, radians a second: 34 degrees. */
    static final double TURN_AT_MASS = 0.6;
    static final double LEAST_TURN = 0.08;
    static final double MOST_TURN = 1.4;

    private SwivelFlight() {
    }

    /**
     * How fast a ship turns at full stick. Twice as long in every direction is eight times the mass and half the rate.
     *
     * @param massKg her mass
     * @return radians a second
     */
    public static double turnRate(double massKg) {
        return Math.max(LEAST_TURN, Math.min(MOST_TURN, TURN_AT_MASS * Math.cbrt(REFERENCE_MASS_KG / massKg)));
    }

    /**
     * Whether an intent is flown by this law. One that holds a heading or matches a velocity keeps the Helm's own.
     *
     * @param intent the intent
     * @return whether it is
     */
    public static boolean flies(HelmIntent intent) {
        return !intent.assists().headingHold() && !intent.assists().velocityMatch();
    }

    /**
     * @param intent the pilot's intent
     * @param kinematics the ship this tick, in space
     * @param stickScale the Helm's throttle, {@code [0, 1]}
     * @param reach how hard her engines push her along a direction on her own axes, m/s²
     * @return what to ask the engines for
     */
    public static AccelerationRequest demand(HelmIntent intent, ShipKinematics kinematics, double stickScale,
            ToDoubleFunction<ModelVector> reach) {
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(reach, "reach");
        ModelVector velocity = kinematics.frame().toModel(kinematics.linearVelocityMetresPerSecond());
        ModelVector spin = kinematics.frame().toModel(kinematics.angularVelocityRadiansPerSecond());
        ModelVector stick = intent.emergencyStop() ? ModelVector.ZERO
                : intent.translation().scaled(intent.throttle() * stickScale);
        ModelVector turn = intent.emergencyStop() ? ModelVector.ZERO
                : intent.rotation().scaled(turnRate(kinematics.mass().massKg()));
        double ahead = stick.z() * CRUISE_METRES_PER_SECOND * (stick.z() < 0.0 ? OTHER_WAYS : 1.0);
        if (ahead > 0.0 && velocity.z() > ahead) {
            // Already faster than asked (a boost, a push): holding ahead never brakes her.
            ahead = velocity.z();
        }
        ModelVector wanted = new ModelVector(stick.x() * CRUISE_METRES_PER_SECOND * OTHER_WAYS,
                stick.y() * CRUISE_METRES_PER_SECOND * OTHER_WAYS, ahead);
        ModelVector push = wanted.minus(velocity).scaled(VELOCITY_GAIN);
        if (coasts(intent, stick)) {
            push = ModelVector.ZERO;
        }
        // The slide has first call on the engines. Ahead and astern get what is left, and never less than half.
        ModelVector along = new ModelVector(0.0, 0.0, push.z());
        ModelVector across = within(new ModelVector(push.x(), push.y(), 0.0), reach,
                Math.sqrt(1.0 - square(Math.min(ALONG_SHARE, share(along, reach)))));
        double used = share(across, reach);
        push = across.plus(within(along, reach, Math.sqrt(1.0 - square(used))));
        return new AccelerationRequest(push, turn.minus(spin).scaled(RATE_GAIN), ModelVector.ZERO);
    }

    /** A pilot who switched velocity damping off drifts with the stick centred, as any ship of theirs does. */
    private static boolean coasts(HelmIntent intent, ModelVector stick) {
        return intent.handling() == HelmIntent.Handling.FIGHTER && !intent.emergencyStop()
                && !intent.assists().linearDamping() && stick.length() == 0.0;
    }

    private static double square(double value) {
        return value * value;
    }

    /** How much of {@link #PUSH_SHARE} a push takes, at most all of it. */
    private static double share(ModelVector push, ToDoubleFunction<ModelVector> reach) {
        double asked = push.length();
        if (asked < 1.0e-9) {
            return 0.0;
        }
        double most = PUSH_SHARE * reach.applyAsDouble(push.scaled(1.0 / asked));
        return most > 0.0 ? Math.min(1.0, asked / most) : 1.0;
    }

    /** A push held to a part of what her engines give that way. */
    private static ModelVector within(ModelVector push, ToDoubleFunction<ModelVector> reach, double part) {
        double asked = push.length();
        if (asked < 1.0e-9) {
            return ModelVector.ZERO;
        }
        double most = part * PUSH_SHARE * Math.max(0.0, reach.applyAsDouble(push.scaled(1.0 / asked)));
        return asked > most ? push.scaled(most / asked) : push;
    }
}
