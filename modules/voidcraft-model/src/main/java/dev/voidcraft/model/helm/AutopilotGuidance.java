package dev.voidcraft.model.helm;

import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * The autopilot's guidance law: from where she is and how she is moving, the stick a pilot would
 * hold to bring her to a point and stop there (Issue #283, ADR-0077).
 *
 * <p><b>It moves the stick, and only the stick.</b> What it returns is a {@link HelmIntent} of the
 * same shape a console key sends — translation and rotation in {@code [-1, 1]}, weight support
 * armed — and {@link FlightController} turns it into a demand exactly as it turns a key into one,
 * throttle included. Nothing here is a force, a velocity written to the hull, or a demand the
 * allocator would not also take from a person: an autopilot that could do what the keys cannot
 * would be the parallel simulation AGENTS.md rules out.
 *
 * <p><b>The law.</b> Each axis is two nested loops, the inner one being the loop the stick already
 * closes:
 *
 * <ul>
 *   <li><b>Horizontal.</b> A commanded velocity toward the destination — the smallest of a cruise
 *       limit, a braking curve {@code √(2·a·d)} and a linear approach {@code k·d} — plus the
 *       destination's own velocity, then an acceleration {@code K·(v_cmd − v)} put on the stick in
 *       the ship's own axes. The braking deceleration {@code a} is half of the lesser of what a full
 *       key asks for at the current throttle and what her own working thrusters can push in the
 *       direction she has to brake — the <i>measured</i> achievable deceleration
 *       ({@link #achievableAcceleration}) — so a hull with main engines aft and two small thrusters
 *       forward starts braking early enough for the small thrusters, not for the main engines.
 *       {@code k = K/4} makes the linear part critically damped, so the approach does not ring.
 *   <li><b>Vertical.</b> The same curve, on the climb rate hover's Up and Down keys already command
 *       (ten metres a second at full throttle), with hover's own vertical damping gain as the inner
 *       loop.
 *   <li><b>Heading.</b> A yaw rate toward the destination (or the target, when the leg names one to
 *       face), on the turn rate hover's yaw keys command. Pitch and roll are left centred, so the
 *       existing hover assist holds her level.
 * </ul>
 *
 * <p>Everything is bounded by the stick's own range, so the most the autopilot can ask is what a
 * pilot holding the keys down can ask, and the throttle limits it the same way.
 */
public final class AutopilotGuidance {

    /** A waypoint is reached within this distance... */
    public static final double ARRIVAL_TOLERANCE_METRES = 3.0;

    /** ...and with her speed relative to it below this. */
    public static final double ARRIVAL_SPEED_METRES_PER_SECOND = 0.5;

    /** The fastest the autopilot flies toward a destination. */
    public static final double CRUISE_METRES_PER_SECOND = 40.0;

    /**
     * Beyond this horizontal distance a leg that faces its direction of travel turns her bow onto
     * it, so her main engines (which push only forward, ADR-0014) can carry the burn. Inside it she
     * keeps her heading: turning on the spot for the last few metres is a spin, not a course.
     */
    public static final double FACE_TRAVEL_BEYOND_METRES = 20.0;

    /** How hard the commanded velocity is chased: the outer loop's velocity gain, 1/s. */
    static final double VELOCITY_GAIN_PER_SECOND = 1.2;

    /** The linear approach gain, a quarter of {@link #VELOCITY_GAIN_PER_SECOND}: critically damped. */
    static final double POSITION_GAIN_PER_SECOND = VELOCITY_GAIN_PER_SECOND / 4.0;

    /**
     * The share of the achievable deceleration the braking curve plans on. The achievable figure is
     * what the thrusters could push if nothing else were asked of them; half leaves room for the
     * torque they must balance and the heading they must hold while they do.
     */
    static final double BRAKING_SHARE = 0.5;

    /** The gentlest braking the curve plans on, however little the ship has. */
    static final double MIN_BRAKING_METRES_PER_SECOND_SQUARED = 0.02;

    /** The vertical braking the curve plans on: well inside lift's margin over gravity. */
    static final double VERTICAL_BRAKING_METRES_PER_SECOND_SQUARED = 2.0;

    /** Below this closing speed an arrival time is not worth stating. */
    static final double MIN_CLOSING_FOR_ETA_METRES_PER_SECOND = 0.1;

    /** Below this relative speed she is not moving anywhere worth braking against. */
    static final double MOVING_METRES_PER_SECOND = 0.1;

    private AutopilotGuidance() {
    }

    /**
     * Where one tick of flight is going.
     *
     * @param destination the world point to bring her position ({@link WaypointGeometry#shipPosition})
     *     to
     * @param destinationVelocity how that point is moving, m/s on world axes; zero for a fixed point
     * @param face a world point to keep her bow on, empty to use {@code faceTravel}
     * @param faceTravel whether, with no point to face, she turns her bow onto the direction of
     *     travel while she is far from the destination
     * @param cruiseMetresPerSecond the fastest she is flown toward the destination:
     *     {@link #CRUISE_METRES_PER_SECOND} for every leg but a planetary interception's (ADR-0181)
     * @param arriveInSeconds for a leg to pass a point by a time (a planetary interception, ADR-0181), the seconds
     *     until then: she is paced to be there {@link #PASS_EARLY_SHARE} early, not braked to stop on it; empty for
     *     every other leg, which brakes to stop on its destination
     */
    public record Leg(WorldPoint destination, WorldVector destinationVelocity, Optional<WorldPoint> face,
            boolean faceTravel, double cruiseMetresPerSecond, OptionalDouble arriveInSeconds) {

        public Leg {
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(destinationVelocity, "destinationVelocity");
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(arriveInSeconds, "arriveInSeconds");
            if (!Double.isFinite(cruiseMetresPerSecond) || cruiseMetresPerSecond <= 0.0) {
                throw new IllegalArgumentException("a leg's cruise must be positive, got " + cruiseMetresPerSecond);
            }
            if (arriveInSeconds.isPresent() && Double.isNaN(arriveInSeconds.getAsDouble())) {
                throw new IllegalArgumentException("a leg's arrival time must be a number");
            }
        }

        /**
         * A leg that brakes to stop on its destination, at a given cruise.
         *
         * @param destination where to bring her
         * @param destinationVelocity how it moves
         * @param face a point to face
         * @param faceTravel whether to face the course when far out
         * @param cruiseMetresPerSecond the fastest she is flown toward it
         */
        public Leg(WorldPoint destination, WorldVector destinationVelocity, Optional<WorldPoint> face,
                boolean faceTravel, double cruiseMetresPerSecond) {
            this(destination, destinationVelocity, face, faceTravel, cruiseMetresPerSecond, OptionalDouble.empty());
        }

        /**
         * A leg at the ordinary cruise.
         *
         * @param destination where to bring her
         * @param destinationVelocity how it moves
         * @param face a point to face
         * @param faceTravel whether to face the course when far out
         */
        public Leg(WorldPoint destination, WorldVector destinationVelocity, Optional<WorldPoint> face,
                boolean faceTravel) {
            this(destination, destinationVelocity, face, faceTravel, CRUISE_METRES_PER_SECOND);
        }

        /**
         * A fixed point, flown to with the bow on the course.
         *
         * @param destination the point
         * @return the leg
         */
        public static Leg toPoint(WorldPoint destination) {
            return new Leg(destination, WorldVector.ZERO, Optional.empty(), true);
        }

        /**
         * A fixed point, held without turning.
         *
         * @param destination the point
         * @return the leg
         */
        public static Leg holding(WorldPoint destination) {
            return new Leg(destination, WorldVector.ZERO, Optional.empty(), false);
        }
    }

    /**
     * One tick's stick and what it was computed from.
     *
     * @param intent the stick to fly
     * @param distanceMetres straight-line distance from her position to the destination
     * @param closingMetresPerSecond how fast that distance is shrinking; negative when opening
     * @param relativeSpeedMetresPerSecond her speed relative to the destination's
     * @param etaSeconds the time to the destination at the current closing speed, empty when she is
     *     not closing; zero once within tolerance
     * @param withinTolerance within {@link #ARRIVAL_TOLERANCE_METRES} and slower than
     *     {@link #ARRIVAL_SPEED_METRES_PER_SECOND} relative to it
     * @param brakingMetresPerSecondSquared the deceleration the braking curve planned on this tick
     */
    public record Steer(
            HelmIntent intent,
            double distanceMetres,
            double closingMetresPerSecond,
            double relativeSpeedMetresPerSecond,
            OptionalDouble etaSeconds,
            boolean withinTolerance,
            double brakingMetresPerSecondSquared) {

        public Steer {
            Objects.requireNonNull(intent, "intent");
            Objects.requireNonNull(etaSeconds, "etaSeconds");
        }
    }

    /**
     * The direction she would have to push, on world axes, to brake her approach to a leg: against
     * her horizontal motion relative to it, or — at rest — back from it, which is where a burn toward
     * it will have to be stopped.
     *
     * @param leg where she is going
     * @param frame her frame
     * @param velocity her world velocity
     * @return a horizontal world unit vector, or zero when she is on the point and still
     */
    public static WorldVector brakingDirection(Leg leg, ShipFrame frame, WorldVector velocity) {
        Objects.requireNonNull(leg, "leg");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(velocity, "velocity");
        WorldVector relative = velocity.minus(leg.destinationVelocity());
        WorldVector moving = new WorldVector(relative.x(), 0.0, relative.z());
        if (moving.length() > MOVING_METRES_PER_SECOND) {
            return moving.scaled(-1.0 / moving.length());
        }
        WorldVector toGo = leg.destination().minus(WaypointGeometry.shipPosition(frame));
        WorldVector across = new WorldVector(toGo.x(), 0.0, toGo.z());
        return across.length() > 1.0e-9 ? across.scaled(-1.0 / across.length()) : WorldVector.ZERO;
    }

    /**
     * The acceleration her working thrusters could give along one direction: the push of every
     * actuator the allocator last found feasible that points that way at all, over her mass.
     *
     * <p>Measured, not assumed: the feasible set is the allocator's own answer after health, power,
     * heat and control state, so a thruster shot away or starved stops counting the tick it stops
     * being able to push. It is an upper bound — it ignores the torque a lopsided set must balance —
     * which is why the braking curve plans on only {@link #BRAKING_SHARE} of it.
     *
     * @param solution the ship's last committed propulsion answer
     * @param directionOnShip the direction on ship axes; need not be unit
     * @param massKg her mass
     * @return m/s², zero when nothing pushes that way or the direction is zero
     */
    public static double achievableAcceleration(PropulsionSolution solution, ModelVector directionOnShip,
            double massKg) {
        Objects.requireNonNull(solution, "solution");
        Objects.requireNonNull(directionOnShip, "directionOnShip");
        double length = directionOnShip.length();
        if (length < 1.0e-9 || !(massKg > 0.0)) {
            return 0.0;
        }
        ModelVector unit = directionOnShip.scaled(1.0 / length);
        double push = 0.0;
        for (FeasibleActuator actuator : solution.feasibility().feasible()) {
            double along = actuator.descriptor().thrustDirection().dot(unit);
            if (along > 0.0) {
                push += actuator.effectiveMaxThrustNewtons() * along;
            }
        }
        return push / massKg;
    }

    /**
     * The stick for one tick.
     *
     * @param leg where she is going
     * @param frame her frame this tick
     * @param velocity her linear velocity, world axes
     * @param throttle the Helm's throttle, which scales the stick this returns when it is flown
     * @param brakingCapacity how hard she can decelerate along {@link #brakingDirection}, m/s²:
     *     {@link #achievableAcceleration} for a real hull, {@link Double#POSITIVE_INFINITY} to plan on
     *     the stick alone
     * @param gains the Helm's assist gains
     * @return the stick and its telemetry
     */
    public static Steer steer(
            Leg leg,
            ShipFrame frame,
            WorldVector velocity,
            HelmThrottle throttle,
            double brakingCapacity,
            AssistGains gains) {
        Objects.requireNonNull(leg, "leg");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(throttle, "throttle");
        Objects.requireNonNull(gains, "gains");
        WorldPoint here = WaypointGeometry.shipPosition(frame);
        WorldVector toGo = leg.destination().minus(here);
        WorldVector relative = velocity.minus(leg.destinationVelocity());
        double distance = toGo.length();
        double relativeSpeed = relative.length();
        double closing = distance > 1.0e-9 ? relative.dot(toGo) / distance : 0.0;
        boolean within = distance <= ARRIVAL_TOLERANCE_METRES && relativeSpeed <= ARRIVAL_SPEED_METRES_PER_SECOND;
        OptionalDouble eta = within
                ? OptionalDouble.of(0.0)
                : closing > MIN_CLOSING_FOR_ETA_METRES_PER_SECOND
                        ? OptionalDouble.of(distance / closing)
                        : OptionalDouble.empty();
        double scale = throttle.fraction();
        if (scale <= 0.0) {
            // A closed throttle turns every key into a centred stick; the autopilot is no different.
            return new Steer(centred(), distance, closing, relativeSpeed, eta, within, 0.0);
        }

        // Horizontal: a velocity toward the destination, braked to stop on it, chased on the stick.
        double linearAuthority = gains.stickLinearMetresPerSecondSquared() * scale;
        double capacity = Double.isNaN(brakingCapacity) ? 0.0 : Math.max(0.0, brakingCapacity);
        double braking = Math.max(MIN_BRAKING_METRES_PER_SECOND_SQUARED,
                BRAKING_SHARE * Math.min(linearAuthority, capacity));
        WorldVector horizontal = new WorldVector(toGo.x(), 0.0, toGo.z());
        double horizontalDistance = horizontal.length();
        double wanted = leg.arriveInSeconds().isPresent()
                ? passSpeed(horizontalDistance, leg.cruiseMetresPerSecond(), leg.arriveInSeconds().getAsDouble())
                : approachSpeed(horizontalDistance, leg.cruiseMetresPerSecond(), braking, POSITION_GAIN_PER_SECOND);
        WorldVector commanded = horizontalDistance > 1.0e-9
                ? horizontal.scaled(wanted / horizontalDistance)
                : WorldVector.ZERO;
        commanded = commanded.plus(new WorldVector(
                leg.destinationVelocity().x(), 0.0, leg.destinationVelocity().z()));
        WorldVector acceleration = commanded.minus(new WorldVector(velocity.x(), 0.0, velocity.z()))
                .scaled(VELOCITY_GAIN_PER_SECOND);
        ModelVector onShip = WaypointGeometry.onShipAxes(frame, acceleration);
        double port = onShip.x() / linearAuthority;
        double bow = onShip.z() / linearAuthority;
        double largest = Math.max(Math.abs(port), Math.abs(bow));
        if (largest > 1.0) {
            // Scaled as one, so a saturated stick still points where the acceleration does.
            port /= largest;
            bow /= largest;
        }
        boolean pass = leg.arriveInSeconds().isPresent();
        if (pass) {
            // A pass is flown as a hull with spinal mains must fly it (ADR-0181, found live): thrust along her bow,
            // with the trim across it held inside the mains' cone so the allocator keeps them, and her bow turned onto
            // the acceleration she needs (below). Asked for 15 degrees or more off her bow, the allocator excludes
            // every main engine and she crawls on her small thrusters: at Luna, 25 m/s on 0.7 m/s^2 of a rated 3.97.
            double trim = Math.tan(PASS_TRIM_RADIANS) * Math.abs(bow);
            port = Math.max(-trim, Math.min(trim, port));
        }

        // Vertical: the same curve on the climb rate hover's Up and Down keys command.
        double climbAuthority = FlightController.HOVER_CLIMB_METRES_PER_SECOND * scale;
        double rise = toGo.y();
        double climb = Math.signum(rise) * approachSpeed(Math.abs(rise), climbAuthority,
                VERTICAL_BRAKING_METRES_PER_SECOND_SQUARED, gains.dampingLinearPerSecond() / 4.0)
                + leg.destinationVelocity().y();
        double up = clamp(climb / climbAuthority);

        // Heading: a turn rate onto the point to face, or onto the course while she is far out.
        Optional<WorldVector> face = leg.face().map(point -> point.minus(here));
        if (face.isEmpty() && pass && acceleration.length() > PASS_FACE_METRES_PER_SECOND_SQUARED) {
            // Onto the acceleration she needs, which is a flip to brake on her mains when she must shed speed.
            face = Optional.of(acceleration);
        } else if (face.isEmpty() && leg.faceTravel() && horizontalDistance > FACE_TRAVEL_BEYOND_METRES) {
            face = Optional.of(horizontal);
        }
        double yaw = 0.0;
        if (face.isPresent()) {
            double turn = WaypointGeometry.turnToFaceRadians(frame, face.get());
            double turnAuthority = FlightController.HOVER_TURN_RADIANS_PER_SECOND * scale;
            yaw = clamp(gains.dampingAngularPerSecond() / 4.0 * turn / turnAuthority);
        }
        HelmIntent intent = new HelmIntent(
                new ModelVector(clamp(port), up, clamp(bow)),
                new ModelVector(0.0, yaw, 0.0),
                Optional.empty(),
                Optional.empty(),
                1.0,
                AssistFlags.HOVER,
                false);
        return new Steer(intent, distance, closing, relativeSpeed, eta, within, braking);
    }

    /**
     * The speed to pass a point by a time at (ADR-0181): the distance over the time left, less a share of it so she is
     * early rather than late, never under a second, and never over the limit. Being early is free: as the time runs
     * down with her at the point the speed asked falls to nothing and she waits on it. Being late is a miss. No braking
     * curve: nothing has to stop on the point, and a stop braked on reverse thrusters alone may take many times longer
     * than the time there is.
     *
     * @param distance how far the point is
     * @param limit the cruise
     * @param secondsLeft the time until she must be there
     * @return the speed to close at
     */
    static double passSpeed(double distance, double limit, double secondsLeft) {
        double left = Math.max(PASS_MIN_SECONDS, secondsLeft * (1.0 - PASS_EARLY_SHARE));
        return Math.max(0.0, Math.min(limit, distance / left));
    }

    /**
     * The most a pass trims across her bow (ADR-0181): inside the 15 degree cone a spinal main engine fires in
     * ({@code ThrusterDiscoveryRules.MAIN_ENGINE_CONE_RADIANS}), with margin for the vertical channel.
     */
    public static final double PASS_TRIM_RADIANS = Math.toRadians(12);

    /** Below this wanted acceleration a pass keeps her heading rather than chase noise round the compass. */
    public static final double PASS_FACE_METRES_PER_SECOND_SQUARED = 0.2;

    /** The share of the time left a pass is planned to be early by (ADR-0181). */
    public static final double PASS_EARLY_SHARE = 0.25;

    /** The least time a pass is paced over, so a point reached or overdue is closed at once, not divided by zero. */
    static final double PASS_MIN_SECONDS = 1.0;

    /**
     * The speed to close a distance at: the least of a limit, a braking curve that stops on the
     * point at a planned deceleration, and a linear approach that settles without ringing.
     *
     * @param distance the distance to go, non-negative
     * @param limit the fastest allowed
     * @param braking the planned deceleration
     * @param gain the linear approach gain, 1/s
     * @return the speed, non-negative
     */
    static double approachSpeed(double distance, double limit, double braking, double gain) {
        return Math.max(0.0, Math.min(limit, Math.min(Math.sqrt(2.0 * braking * distance), gain * distance)));
    }

    private static HelmIntent centred() {
        return new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.HOVER, false);
    }

    private static double clamp(double stick) {
        if (!Double.isFinite(stick)) {
            return 0.0;
        }
        return Math.max(-1.0, Math.min(1.0, stick));
    }
}
