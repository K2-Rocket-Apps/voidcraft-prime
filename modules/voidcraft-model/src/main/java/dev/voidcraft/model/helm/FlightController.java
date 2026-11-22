package dev.voidcraft.model.helm;

import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns admitted Helm intent and the tick's kinematics into one acceleration request.
 *
 * <p>The request is the ask. Issue #12's allocator is the only path that turns it into force;
 * this class never publishes a wrench and never scales a demand up because actuators were lost.
 * Assists add to the stick in the same units, so a heading hold that the remaining thrusters
 * cannot meet saturates the same way a hard stick would.
 *
 * <p>Ship +Z is forward. Rotation stick {@code (x, y, z)} is angular demand about ship
 * {@code (x, y, z)}: pitch, yaw, and roll.
 */
public final class FlightController {

    /** Ship-local forward: the bow direction heading hold aligns. */
    public static final ModelVector FORWARD = new ModelVector(0, 0, 1);

    /** Ship-local up: the axis a hovering hull keeps on the world's up. */
    public static final ModelVector SHIP_UP = new ModelVector(0, 1, 0);

    private static final double MAX_LINEAR_METRES_PER_SECOND_SQUARED = 50.0;
    private static final double MAX_ANGULAR_RADIANS_PER_SECOND_SQUARED = 8.0;
    /** Fighter full-stick target: ninety degrees per second, still limited by the installed thrusters. */
    public static final double FIGHTER_TURN_RADIANS_PER_SECOND = Math.PI / 2;
    /** Bounded rate error response; raw and stabilized flight share this physical acceleration ceiling. */
    public static final double FIGHTER_ANGULAR_ACCELERATION = 2.0;
    private static final double FIGHTER_RATE_GAIN = 4.0;

    private FlightController() {
    }

    /**
     * Compute the acceleration request for one tick.
     *
     * @param intent the last admitted intent; idle when none
     * @param kinematics the tick's bound physics view
     * @param gains configurable scales
     * @param lockedHeading world heading captured when heading-hold armed without a target
     * @return the demand fed to {@code PropulsionCommands}
     */
    public static AccelerationRequest demand(
            HelmIntent intent,
            ShipKinematics kinematics,
            AssistGains gains,
            Optional<WorldVector> lockedHeading) {
        return demand(intent, kinematics, gains, lockedHeading, 1.0);
    }

    /**
     * Compute the acceleration request for one tick with the Helm's throttle on the stick.
     *
     * <p>The throttle ({@link HelmThrottle}, Issue #283) scales what the <i>pilot</i> asks for and
     * nothing else: the translation stick, the rotation stick, and the climb rate Up and Down
     * command under hover. Weight support, hover's levelling and altitude hold, damping, heading
     * hold, velocity match and an emergency stop are assists, and are the same at any throttle — a
     * hull at ten per cent still hovers, holds her altitude and stops as she does at full
     * (ADR-0077). A scale of {@code 1} is exactly {@link #demand(HelmIntent, ShipKinematics,
     * AssistGains, Optional)}.
     *
     * @param intent the last admitted intent; idle when none
     * @param kinematics the tick's bound physics view
     * @param gains configurable scales
     * @param lockedHeading world heading captured when heading-hold armed without a target
     * @param stickScale the Helm's throttle as a fraction, {@code [0, 1]}
     * @return the demand fed to {@code PropulsionCommands}
     */
    public static AccelerationRequest demand(
            HelmIntent intent,
            ShipKinematics kinematics,
            AssistGains gains,
            Optional<WorldVector> lockedHeading,
            double stickScale) {
        return demand(intent, kinematics, gains, lockedHeading, stickScale, HoverVertical.FINE,
                Double.POSITIVE_INFINITY);
    }

    /**
     * Compute the acceleration request for one tick with the Helm's throttle and vertical mode.
     *
     * <p>{@code vertical} decides only what a held Up or Down asks for under hover ({@link HoverVertical}): in
     * {@link HoverVertical#FULL} everything her lift and downward thrust can give, toward
     * {@link #FULL_CLIMB_METRES_PER_SECOND}; in {@link HoverVertical#FINE} a steady
     * {@link #HOVER_CLIMB_METRES_PER_SECOND}. Released, both hold her altitude (ADR-0064 Amendment 1). The older
     * overloads fly {@code FINE}, the law they were written against.
     *
     * <p>{@code liftCapacity} is how hard, in m/s², the actuators the allocator last found feasible can push her along
     * the world's up ({@code AutopilotGuidance.achievableAcceleration}); {@code FULL} keeps a share of it in reserve
     * for attitude ({@link #fullSupport}). {@link Double#POSITIVE_INFINITY} when unknown. {@code FINE} ignores it.
     *
     * @param intent the last admitted intent; idle when none
     * @param kinematics the tick's bound physics view
     * @param gains configurable scales
     * @param lockedHeading world heading captured when heading-hold armed without a target
     * @param stickScale the Helm's throttle as a fraction, {@code [0, 1]}
     * @param vertical how hover's Up and Down are flown
     * @param liftCapacity m/s² her feasible actuators can push along the world's up; infinite when unknown
     * @return the demand fed to {@code PropulsionCommands}
     */
    public static AccelerationRequest demand(
            HelmIntent intent,
            ShipKinematics kinematics,
            AssistGains gains,
            Optional<WorldVector> lockedHeading,
            double stickScale,
            HoverVertical vertical,
            double liftCapacity) {
        return demand(intent, kinematics, gains, lockedHeading, stickScale, vertical, liftCapacity,
                ClearAirCorridor.NONE);
    }

    /**
     * As {@link #demand(HelmIntent, ShipKinematics, AssistGains, Optional, double, HoverVertical, double)}, with
     * {@link HoverVertical#FINE}'s Up and Down flying {@link ClearAirCorridor}'s faster climb rate above her
     * dimension's clear-air floor (ADR-0170 Amendment 1), on a curve planned on the braking her {@code liftCapacity}
     * allows ({@link ClearAirCorridor#plannedBraking}). {@link HoverVertical#FULL} and a weightless dimension ignore
     * the floor.
     *
     * @param intent the last admitted intent; idle when none
     * @param kinematics the tick's bound physics view
     * @param gains configurable scales
     * @param lockedHeading world heading captured when heading-hold armed without a target
     * @param stickScale the Helm's throttle as a fraction, {@code [0, 1]}
     * @param vertical how hover's Up and Down are flown
     * @param liftCapacity m/s² her feasible actuators can push along the world's up; infinite when unknown
     * @param clearAirFloorY the world y her dimension's clear air begins at, or {@link ClearAirCorridor#NONE}
     * @return the demand fed to {@code PropulsionCommands}
     */
    public static AccelerationRequest demand(
            HelmIntent intent,
            ShipKinematics kinematics,
            AssistGains gains,
            Optional<WorldVector> lockedHeading,
            double stickScale,
            HoverVertical vertical,
            double liftCapacity,
            double clearAirFloorY) {
        Objects.requireNonNull(vertical, "vertical");
        if (Double.isNaN(liftCapacity) || liftCapacity < 0.0) {
            throw new IllegalArgumentException("lift capacity must be non-negative, got " + liftCapacity);
        }
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(kinematics, "kinematics");
        Objects.requireNonNull(gains, "gains");
        Objects.requireNonNull(lockedHeading, "lockedHeading");
        if (!Double.isFinite(stickScale) || stickScale < 0.0 || stickScale > 1.0) {
            throw new IllegalArgumentException("stick scale must be in [0, 1], got " + stickScale);
        }
        ShipFrame frame = kinematics.frame();
        ModelVector linearVelocity = frame.toModel(kinematics.linearVelocityMetresPerSecond());
        ModelVector angularVelocity = frame.toModel(kinematics.angularVelocityRadiansPerSecond());
        boolean fighter = intent.handling() == HelmIntent.Handling.FIGHTER;

        ModelVector support = intent.assists().hover() || intent.assists().weightSupport()
                ? support(frame) : ModelVector.ZERO;
        if (intent.emergencyStop()) {
            // In the air an emergency stop keeps her weight carried and levels her as it damps every
            // rate (ADR-0064 D10); without hover it only damps.
            ModelVector angular = fighter ? fighterAngular(ModelVector.ZERO, angularVelocity, true)
                    : intent.assists().hover()
                    ? stabilise(frame, angularVelocity, ModelVector.ZERO, gains)
                    : angularVelocity.scaled(-gains.dampingAngularPerSecond());
            return new AccelerationRequest(
                    linearVelocity.scaled(-gains.dampingLinearPerSecond()), angular, support);
        }

        AssistFlags assists = intent.assists();
        boolean hovering = assists.hover() && !assists.damping();
        boolean matching = assists.velocityMatch() && intent.velocityTarget().isPresent();
        // Under hover Up and Down command a climb rate (see climb), not an acceleration.
        ModelVector stickTranslation = hovering
                ? new ModelVector(intent.translation().x(), 0.0, intent.translation().z())
                : intent.translation();
        // The throttle is on the stick alone: every term below that is not the stick is unscaled.
        ModelVector stickRotation = intent.rotation().scaled(stickScale);
        ModelVector linear = clamp(
                stickTranslation.scaled(
                        intent.throttle() * stickScale * gains.stickLinearMetresPerSecondSquared()),
                MAX_LINEAR_METRES_PER_SECOND_SQUARED);
        ModelVector angular = fighter
                ? fighterAngular(stickRotation, angularVelocity, assists.angularDamping() || assists.damping())
                : clamp(new ModelVector(
                stickRotation.x() * gains.stickAngularRadiansPerSecondSquared(),
                stickRotation.y() * gains.stickAngularRadiansPerSecondSquared(),
                stickRotation.z() * gains.stickAngularRadiansPerSecondSquared()),
                MAX_ANGULAR_RADIANS_PER_SECOND_SQUARED);

        if (assists.damping()) {
            linear = linear.plus(linearVelocity.scaled(-gains.dampingLinearPerSecond()));
            if (!fighter) {
                angular = angular.plus(angularVelocity.scaled(-gains.dampingAngularPerSecond()));
            }
        } else {
            if (assists.linearDamping()) {
                linear = linear.plus(linearVelocity.scaled(-gains.dampingLinearPerSecond()));
            }
            if (assists.angularDamping() && !fighter) {
                angular = angular.plus(angularVelocity.scaled(-gains.dampingAngularPerSecond()));
            }
        }
        if (hovering) {
            // Hover flies attitude for the pilot: pitch and roll by angle, yaw by rate, and whatever
            // is not pressed held level (see stabilise), replacing the stick's raw acceleration.
            angular = stabilise(frame, angularVelocity, stickRotation, gains);
            if (!matching) {
                // Vertically it flies a climb rate, which with Up and Down released holds altitude.
                // It rides with the weight support, not the maneuver: it is not a direction the
                // pilot asked to go, and in the maneuver it tipped a Forward press out of the main
                // engines' alignment cone whenever she was climbing or sinking (ADR-0064 D10).
                double verticalStick = intent.translation().y() * intent.throttle() * stickScale;
                boolean space = FlightEnvironment.of(frame.dimension()) == FlightEnvironment.SPACE;
                if (vertical == HoverVertical.FULL) {
                    // ADR-0064 Amendment 1: the whole support, weight and climb, is decided in one place.
                    support = fullSupport(frame, linearVelocity, angularVelocity, verticalStick, gains,
                            liftCapacity);
                } else {
                    // FINE: ten metres a second among terrain, ClearAirCorridor's curve in clear air.
                    double limit = space ? HOVER_CLIMB_METRES_PER_SECOND
                            : ClearAirCorridor.verticalLimit(frame.worldAnchor().y(), clearAirFloorY,
                                    ClearAirCorridor.plannedBraking(liftCapacity,
                                            DimensionGravity.metresPerSecondSquared(frame.dimension())));
                    ModelVector climb = climb(frame, linearVelocity, verticalStick, gains, limit);
                    // Weightless (Issue #37): there is no weight to carry and no gravity to let a
                    // rising hull fall back, so the hold pushes either way, on whatever thrusters
                    // point that way. It still rides as support rather than maneuver, for the reason
                    // above: in the maneuver it tipped Forward out of the mains' cone here too.
                    support = space ? climb : carried(frame, climb);
                }
                if (space && !assists.linearDamping() && stickTranslation.x() == 0.0 && stickTranslation.z() == 0.0) {
                    // And nothing in space slows her across the world either, so with no translation
                    // key held the hold keeps her at rest there too (see stationKeeping).
                    linear = linear.plus(stationKeeping(frame, linearVelocity, gains));
                }
            }
        }
        if (assists.headingHold()) {
            Optional<WorldVector> heading = intent.headingTarget().or(() -> lockedHeading);
            if (heading.isPresent()) {
                angular = angular.plus(headingDemand(
                        frame, heading.get(), angularVelocity, gains));
            }
        }
        if (matching) {
            ModelVector desired = frame.toModel(intent.velocityTarget().get());
            linear = linear.plus(desired.minus(linearVelocity).scaled(
                    gains.velocityProportionalPerSecond()));
        }
        return new AccelerationRequest(
                clamp(linear, MAX_LINEAR_METRES_PER_SECOND_SQUARED),
                clamp(angular, fighter ? FIGHTER_ANGULAR_ACCELERATION : MAX_ANGULAR_RADIANS_PER_SECOND_SQUARED),
                support);
    }

    private static ModelVector fighterAngular(ModelVector stick, ModelVector velocity, boolean stabilized) {
        // Rate targets replace patrol gains (0.4 / 1.2 = 19 degrees/s). Real allocation still limits the response.
        ModelVector demand = stabilized
                ? stick.scaled(FIGHTER_TURN_RADIANS_PER_SECOND).minus(velocity).scaled(FIGHTER_RATE_GAIN)
                : stick.scaled(FIGHTER_ANGULAR_ACCELERATION);
        return clamp(demand, FIGHTER_ANGULAR_ACCELERATION);
    }

    /**
     * One gravity straight up in the world, on ship axes: the acceleration that exactly carries the
     * hull's weight whatever her attitude. Valkyrien Skies integrates every ship under her dimension's
     * gravity ({@link DimensionGravity}); this is the feed-forward that cancels it, so a centred stick
     * holds altitude and UP and DOWN are symmetric about a hover rather than about a fall. In
     * voidcraft:space there is none, and nothing to cancel.
     *
     * @param frame the tick's frame
     * @return the support acceleration on ship axes
     */
    static ModelVector support(ShipFrame frame) {
        double gravity = DimensionGravity.metresPerSecondSquared(frame.dimension());
        return gravity == 0.0 ? ModelVector.ZERO : frame.toModel(new WorldVector(0.0, gravity, 0.0));
    }

    /**
     * The attitude a hovering hull keeps on the axes nobody is turning her about: level in pitch and
     * roll, and not spinning in yaw.
     *
     * <p>Weight support carries a hull but holds nothing about how she sits, and a hull in the air
     * with only that tips on whatever torque is left — the few metres between the centre of mass the
     * solve takes arms about and the one Valkyrien Skies integrates about, a pad she scraped leaving.
     * Live, the Endeavour went from level to 37 degrees nose-up in a four-second climb and over on her
     * back by the next key, with the allocator asking 20 kN·m against a 0.15 rad/s pitch. So on each
     * of pitch and roll the pilot is not pressing, this asks her ship-up axis back toward the world's
     * up (proportional on the tilt, derivative on the rate), and on yaw it damps the rate. A held pitch or
     * roll key tilts her to {@link #HOVER_MAX_TILT_RADIANS} and holds it; a held yaw key turns her at
     * {@link #HOVER_TURN_RADIANS_PER_SECOND}. Release a key and she levels, or stops turning.
     *
     * @param frame the tick's frame
     * @param angularVelocity the hull's angular velocity on ship axes
     * @param stick the rotation stick; a non-zero component is the pilot's axis
     * @param gains heading proportional gain levels, angular damping gain damps
     * @return the stabilising angular acceleration on ship axes
     */
    static ModelVector stabilise(ShipFrame frame, ModelVector angularVelocity, ModelVector stick, AssistGains gains) {
        ModelVector up = frame.toModel(new WorldVector(0.0, 1.0, 0.0));
        ModelVector axis = SHIP_UP.cross(up);
        double sine = axis.length();
        double angle = Math.atan2(sine, SHIP_UP.dot(up));
        ModelVector level = sine < 1.0e-12
                ? (angle > 1.0 ? new ModelVector(angle, 0, 0) : ModelVector.ZERO)
                : axis.scaled(angle / sine);
        double kp = gains.headingProportionalPerSecondSquared();
        double kd = gains.dampingAngularPerSecond();
        // Pitch and roll fly by angle: a held key tilts her to HOVER_MAX_TILT and holds it there, a
        // released one levels her (the target tilt is zero). Yaw flies by rate.
        double pitch = kp * (stick.x() * HOVER_MAX_TILT_RADIANS + level.x()) - kd * angularVelocity.x();
        double yaw = stick.y() != 0.0 ? turn(stick.y(), angularVelocity.y(), kd) : -kd * angularVelocity.y();
        double roll = kp * (stick.z() * HOVER_MAX_TILT_RADIANS + level.z()) - kd * angularVelocity.z();
        return new ModelVector(pitch, yaw, roll);
    }

    /**
     * The most a hovering hull is tilted by a held pitch or roll key: twenty degrees. Live, a rate
     * command held for two seconds put the Endeavour at 59 degrees nose-up; her pilot slid away from the
     * Helm, the next key was refused, and she went over. A deck at twenty degrees is still one crew can
     * stand on.
     */
    public static final double HOVER_MAX_TILT_RADIANS = Math.toRadians(20.0);

    /**
     * The most a hovering hull is turned by a held yaw key, in rad/s: about fourteen degrees a second.
     * A key that asked for acceleration instead spun the Endeavour up to 0.74 rad/s in three seconds
     * live, which carried her pilot out of reach of the Helm (WRONG_CONTEXT on the next key) and took a
     * held Pitch Up past 30 degrees.
     */
    public static final double HOVER_TURN_RADIANS_PER_SECOND = 0.25;

    private static double turn(double stick, double rate, double kd) {
        return kd * (stick * HOVER_TURN_RADIANS_PER_SECOND - rate);
    }

    /**
     * The most a hovering hull climbs or sinks on a held Up or Down key: ten metres a second.
     * Live, Up asked for an acceleration and she climbed at 51 m/s; Down released her weight and she
     * fell at 50 m/s, too fast for the server to keep her pilot within reach of the Helm, so the All
     * Stop that followed was refused and she struck the ground.
     */
    public static final double HOVER_CLIMB_METRES_PER_SECOND = 10.0;

    /**
     * Hover's vertical: the world-vertical speed the stick's Up/Down axis commands, reached through
     * the linear damping gain. A released key commands zero, which is the altitude hold.
     *
     * <p>Weight support cancels gravity, so a hull that was climbing kept climbing: live, one UP press
     * and All Stop left the Endeavour rising at 36 m/s through two thousand metres. Horizontal motion
     * still coasts, as All Stop documents; Emergency Stop damps everything.
     *
     * @param frame the tick's frame
     * @param linearVelocity the hull's velocity on ship axes
     * @param stick the Up/Down stick, throttle applied: +1 climbs, -1 sinks
     * @param gains linear damping gain
     * @return the linear acceleration on ship axes
     */
    static ModelVector climb(ShipFrame frame, ModelVector linearVelocity, double stick, AssistGains gains) {
        return climb(frame, linearVelocity, stick, gains, HOVER_CLIMB_METRES_PER_SECOND);
    }

    /**
     * As {@link #climb(ShipFrame, ModelVector, double, AssistGains)}, with a full stick commanding {@code limit}
     * rather than the terrain-layer rate ({@link ClearAirCorridor}).
     */
    static ModelVector climb(ShipFrame frame, ModelVector linearVelocity, double stick, AssistGains gains,
            double limit) {
        ModelVector up = frame.toModel(new WorldVector(0.0, 1.0, 0.0));
        return up.scaled(gains.dampingLinearPerSecond() * (stick * limit - up.dot(linearVelocity)));
    }

    /**
     * The fastest climb or sink a held Up or Down asks for in {@link HoverVertical#FULL}: the Helm's admitted velocity
     * envelope ({@link HelmIntent#MAX_VELOCITY_METRES_PER_SECOND}). It is far beyond what any hull reaches in a
     * pilot's hold of a key, so in practice she climbs on everything her lift gives; it exists so a key held for
     * minutes approaches a bound the rest of the Helm already admits rather than none.
     */
    public static final double FULL_CLIMB_METRES_PER_SECOND = HelmIntent.MAX_VELOCITY_METRES_PER_SECOND;

    /**
     * The most vertical acceleration hover asks for, in m/s²: the controller's own linear ceiling. A full Up asks for
     * this on top of her weight, which is more than any Endeavour's lift can give, so the allocator delivers her full
     * lift; the throttle scales it down for a gentler climb.
     */
    public static final double FULL_CLIMB_ACCELERATION = MAX_LINEAR_METRES_PER_SECOND_SQUARED;

    /**
     * Hover's whole support in {@link HoverVertical#FULL}, along the world's vertical: her weight and the climb term.
     *
     * <ul>
     *   <li>A held key asks for up to {@link #FULL_CLIMB_ACCELERATION} (times the stick) toward {@code stick} times
     *       {@link #FULL_CLIMB_METRES_PER_SECOND}; a released one is {@link #climb}'s altitude hold, bounded at the
     *       same {@link #FULL_CLIMB_ACCELERATION}.</li>
     *   <li><b>Attitude headroom.</b> The support never asks for more than {@link #LIFT_HEADROOM_SHARE} of
     *       {@code liftCapacity}, unless that is less than her weight. One-way lift engines all at full can make no
     *       couple: live, a climb that asked for all of them pitched the Endeavour to 22 degrees.</li>
     *   <li><b>Tilt envelope.</b> Accelerating her the way she is already moving (or from rest), the climb term gives
     *       way to her weight alone between {@link #FULL_TILT_START_RADIANS} and {@link #FULL_TILT_END_RADIANS} of tilt
     *       ({@link #fullPowerAuthority}). Braking never gives way.</li>
     *   <li><b>Downward support</b>, which the propulsion solve meets with whatever pushes down (her dorsal mains), is
     *       asked for only to brake a climb on a hull within {@link #DOWNWARD_TILT_LIMIT_RADIANS} of upright, never at
     *       rest or sinking. A full-power Down is a free fall, and a landed hull is never pushed into the ground. In
     *       space, with no ground and no weight, the support pushes either way.</li>
     * </ul>
     *
     * @param frame the tick's frame
     * @param linearVelocity the hull's velocity on ship axes
     * @param angularVelocity the hull's angular velocity on ship axes, which the tilt envelope looks ahead with
     * @param stick the Up/Down stick, throttle applied: +1 climbs, -1 sinks
     * @param gains linear damping gain, which approaches the target speed
     * @param liftCapacity m/s² her feasible actuators can push along the world's up; infinite when unknown
     * @return the support on ship axes
     */
    static ModelVector fullSupport(ShipFrame frame, ModelVector linearVelocity, ModelVector angularVelocity,
            double stick, AssistGains gains, double liftCapacity) {
        ModelVector up = frame.toModel(new WorldVector(0.0, 1.0, 0.0));
        double gravity = DimensionGravity.metresPerSecondSquared(frame.dimension());
        double rising = up.dot(linearVelocity);
        double target = stick * FULL_CLIMB_METRES_PER_SECOND;
        double limit = stick == 0.0 ? FULL_CLIMB_ACCELERATION : Math.abs(stick) * FULL_CLIMB_ACCELERATION;
        double climb = bounded(gains.dampingLinearPerSecond() * (target - rising), limit);
        boolean braking = climb * rising < 0.0;
        if (stick != 0.0 && !braking) {
            // Envelope protection: tilted, she stops asking for more than her weight, which frees the lift engines to
            // push unevenly and level her. Not FINE's law: at speed that brakes, cuts every lift engine and leaves no
            // couple at all (live, she oscillated to 13.5 degrees).
            climb *= fullPowerAuthority(predictedTilt(up, angularVelocity));
        }
        double lift = gravity + climb;
        double ceiling = Math.max(gravity, LIFT_HEADROOM_SHARE * liftCapacity);
        boolean mayPushDown = gravity == 0.0
                || (rising > 0.0 && tilt(up) <= DOWNWARD_TILT_LIMIT_RADIANS);
        lift = Math.min(lift, ceiling);
        if (!mayPushDown) {
            lift = Math.max(lift, 0.0);
        }
        return lift == 0.0 ? ModelVector.ZERO : up.scaled(lift);
    }

    /**
     * The share of her measured lift capacity a full-power support may ask for (ADR-0064 Amendment 1): the rest is
     * left to the allocator to push unevenly and hold her attitude.
     */
    public static final double LIFT_HEADROOM_SHARE = 0.85;

    /** How far off upright a hull may be for full power to ask her to push down: her dorsal mains then point down. */
    public static final double DOWNWARD_TILT_LIMIT_RADIANS = Math.toRadians(30.0);

    private static double tilt(ModelVector up) {
        return Math.atan2(SHIP_UP.cross(up).length(), SHIP_UP.dot(up));
    }

    /**
     * The tilt, off the world's vertical, at which a full-power climb starts giving way to carrying her weight alone
     * (ADR-0064 Amendment 1). One-way lift engines all at full can make no couple, so a hull pushed off level by
     * whatever the solve does not see (the centre-of-mass difference D6 names, drag on her keel at speed) cannot be
     * levelled while the climb asks for all of them. Live, the Endeavour pitched to 22 degrees in a full-throttle
     * climb.
     */
    public static final double FULL_TILT_START_RADIANS = Math.toRadians(3.0);

    /** The tilt at which a full-power climb has given way entirely: she carries her weight and asks no more. */
    public static final double FULL_TILT_END_RADIANS = Math.toRadians(8.0);

    /**
     * How far ahead, in seconds, the tilt envelope looks at the rate she is tipping at. Live, the Endeavour 2's capital
     * lift tipped her faster than an envelope on the tilt alone could answer, and she overshot to 13 degrees.
     */
    public static final double FULL_TILT_LOOKAHEAD_SECONDS = 1.0;

    /**
     * Her tilt off the world's vertical {@link #FULL_TILT_LOOKAHEAD_SECONDS} from now at the rate she is tipping, never
     * less than her tilt now: a hull already righting herself is judged where she is.
     *
     * @param up the world's up on ship axes
     * @param angularVelocity her angular velocity on ship axes
     * @return the tilt to judge, radians
     */
    static double predictedTilt(ModelVector up, ModelVector angularVelocity) {
        double now = tilt(up);
        ModelVector axis = SHIP_UP.cross(up);
        double sine = axis.length();
        if (sine < 1.0e-9) {
            return now;
        }
        // The world's up seen from the hull turns at -omega x up, so the tilt grows at -omega . (SHIP_UP x up) / |..|.
        double rate = -angularVelocity.dot(axis) / sine;
        return now + Math.max(0.0, rate) * FULL_TILT_LOOKAHEAD_SECONDS;
    }

    /**
     * How much of the full-power climb's authority a hull at this tilt is given.
     *
     * @param tilt her tilt off the world's vertical, radians ({@link #predictedTilt})
     * @return 1 up to {@link #FULL_TILT_START_RADIANS}, falling linearly to 0 at {@link #FULL_TILT_END_RADIANS}
     */
    static double fullPowerAuthority(double tilt) {
        return Math.max(0.0, Math.min(1.0,
                (FULL_TILT_END_RADIANS - tilt) / (FULL_TILT_END_RADIANS - FULL_TILT_START_RADIANS)));
    }

    private static double bounded(double value, double limit) {
        return Math.max(-limit, Math.min(limit, value));
    }

    /**
     * Hover's hold across the world in {@link FlightEnvironment#SPACE}: the hull's velocity off the
     * world's vertical (which {@link #climb} holds), damped through the linear damping gain. It is
     * asked for only while no translation key is held, so it never tips a held Forward out of the main
     * engines' alignment cone, and it pushes only across the world, whatever her attitude.
     *
     * <p>Under gravity a hovering hull coasts horizontally, as All Stop documents, and drag-free air is
     * what the pilot expects. In space it meant a hull let go at speed was never at rest again.
     *
     * @param frame the tick's frame
     * @param linearVelocity the hull's velocity on ship axes
     * @param gains linear damping gain
     * @return the linear acceleration on ship axes
     */
    static ModelVector stationKeeping(ShipFrame frame, ModelVector linearVelocity, AssistGains gains) {
        ModelVector up = frame.toModel(new WorldVector(0.0, 1.0, 0.0));
        ModelVector across = linearVelocity.minus(up.scaled(up.dot(linearVelocity)));
        return across.scaled(-gains.dampingLinearPerSecond());
    }

    /**
     * Weight support with hover's climb term on top, along the world's vertical and never pointing
     * down: lift engines only push up, and slowing a climb faster than gravity would is not a thing
     * they can be asked for — cutting the lift and letting gravity take it is. That is FINE HOVER's law;
     * {@link #fullSupport} is FULL's.
     *
     * @param frame the tick's frame
     * @param climb {@link #climb}'s acceleration on ship axes
     * @return the support to ask for on ship axes
     */
    static ModelVector carried(ShipFrame frame, ModelVector climb) {
        ModelVector up = frame.toModel(new WorldVector(0.0, 1.0, 0.0));
        double lift = DimensionGravity.metresPerSecondSquared(frame.dimension()) + up.dot(climb);
        return lift <= 0.0 ? ModelVector.ZERO : up.scaled(lift);
    }

    private static ModelVector headingDemand(
            ShipFrame frame,
            WorldVector desiredWorld,
            ModelVector angularVelocity,
            AssistGains gains) {
        ModelVector desired = frame.toModel(desiredWorld);
        ModelVector errorAxis = FORWARD.cross(desired);
        double sine = errorAxis.length();
        double cosine = FORWARD.dot(desired);
        double angle = Math.atan2(sine, cosine);
        ModelVector proportional;
        if (sine < 1.0e-12) {
            // Aligned or anti-aligned. Anti-aligned needs an arbitrary axis; +Y is the ship's up.
            proportional = cosine >= 0.0
                    ? ModelVector.ZERO
                    : new ModelVector(0, angle, 0).scaled(gains.headingProportionalPerSecondSquared());
        } else {
            proportional = errorAxis.scaled(gains.headingProportionalPerSecondSquared() * angle / sine);
        }
        ModelVector headingRate = angularVelocity.minus(FORWARD.scaled(FORWARD.dot(angularVelocity)));
        return proportional.plus(headingRate.scaled(-gains.headingDerivativePerSecond()));
    }

    private static ModelVector clamp(ModelVector vector, double maxLength) {
        double length = vector.length();
        if (length <= maxLength) {
            return vector;
        }
        return vector.scaled(maxLength / length);
    }
}
