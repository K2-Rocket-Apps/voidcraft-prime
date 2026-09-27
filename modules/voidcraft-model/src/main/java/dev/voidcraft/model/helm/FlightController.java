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
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(kinematics, "kinematics");
        Objects.requireNonNull(gains, "gains");
        Objects.requireNonNull(lockedHeading, "lockedHeading");
        ShipFrame frame = kinematics.frame();
        ModelVector linearVelocity = frame.toModel(kinematics.linearVelocityMetresPerSecond());
        ModelVector angularVelocity = frame.toModel(kinematics.angularVelocityRadiansPerSecond());

        ModelVector support = intent.assists().hover() ? support(frame) : ModelVector.ZERO;
        if (intent.emergencyStop()) {
            return new AccelerationRequest(
                    linearVelocity.scaled(-gains.dampingLinearPerSecond()),
                    angularVelocity.scaled(-gains.dampingAngularPerSecond()),
                    support);
        }

        ModelVector linear = clamp(
                intent.translation().scaled(intent.throttle() * gains.stickLinearMetresPerSecondSquared()),
                MAX_LINEAR_METRES_PER_SECOND_SQUARED);
        ModelVector angular = clamp(new ModelVector(
                intent.rotation().x() * gains.stickAngularRadiansPerSecondSquared(),
                intent.rotation().y() * gains.stickAngularRadiansPerSecondSquared(),
                intent.rotation().z() * gains.stickAngularRadiansPerSecondSquared()),
                MAX_ANGULAR_RADIANS_PER_SECOND_SQUARED);

        AssistFlags assists = intent.assists();
        if (assists.damping()) {
            linear = linear.plus(linearVelocity.scaled(-gains.dampingLinearPerSecond()));
            angular = angular.plus(angularVelocity.scaled(-gains.dampingAngularPerSecond()));
        }
        if (assists.headingHold()) {
            Optional<WorldVector> heading = intent.headingTarget().or(() -> lockedHeading);
            if (heading.isPresent()) {
                angular = angular.plus(headingDemand(
                        frame, heading.get(), angularVelocity, gains));
            }
        }
        if (assists.hover() && !assists.damping()) {
            angular = angular.plus(stabilise(frame, angularVelocity, intent.rotation(), gains));
        }
        if (assists.velocityMatch() && intent.velocityTarget().isPresent()) {
            ModelVector desired = frame.toModel(intent.velocityTarget().get());
            linear = linear.plus(desired.minus(linearVelocity).scaled(
                    gains.velocityProportionalPerSecond()));
        }
        return new AccelerationRequest(
                clamp(linear, MAX_LINEAR_METRES_PER_SECOND_SQUARED),
                clamp(angular, MAX_ANGULAR_RADIANS_PER_SECOND_SQUARED),
                support);
    }

    /**
     * One gravity straight up in the world, on ship axes: the acceleration that exactly carries the
     * hull's weight whatever her attitude. Valkyrien Skies integrates every ship under Minecraft's
     * own gravity ({@link AssistGains#GRAVITY_METRES_PER_SECOND_SQUARED}); this is the feed-forward
     * that cancels it, so a centred stick holds altitude and UP and DOWN are symmetric about a
     * hover rather than about a fall.
     *
     * @param frame the tick's frame
     * @return the support acceleration on ship axes
     */
    static ModelVector support(ShipFrame frame) {
        return frame.toModel(new WorldVector(0.0, AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED, 0.0));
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
     * up (proportional on the tilt, derivative on the rate), and on yaw it damps the rate. An axis the
     * pilot is pressing is left entirely to the stick; release it and she levels.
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
        return new ModelVector(
                stick.x() != 0.0 ? 0.0 : kp * level.x() - kd * angularVelocity.x(),
                stick.y() != 0.0 ? 0.0 : -kd * angularVelocity.y(),
                stick.z() != 0.0 ? 0.0 : kp * level.z() - kd * angularVelocity.z());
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
