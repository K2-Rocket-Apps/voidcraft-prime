package dev.voidcraft.domain.helm;

import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.AutopilotGuidance;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmThrottle;
import dev.voidcraft.model.helm.NavFix;
import dev.voidcraft.model.helm.WaypointGeometry;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * One engagement of one ship's autopilot: the order, the points it has latched, and the last
 * tick's telemetry. {@link HelmSystem} owns it inside the ship's session and steps it in P6, and
 * nothing else can reach it.
 *
 * <p>Three points are latched rather than recomputed, each for a reason a pilot would recognise:
 * {@code HOLD} holds where she <i>was</i> when it engaged, not wherever she has drifted to; an
 * {@code APPROACH} that has arrived stays at the standoff point it arrived at rather than chasing a
 * contact that drifts ("close to a standoff and stop"); and a target that is lost is held against
 * from where she was when it went, rather than from a stale belief.
 */
final class AutopilotRun {

    /** An arrival is let go of once she is this many tolerances from the point again. */
    static final double ARRIVAL_HYSTERESIS = 2.0;

    /**
     * How far ahead of her a {@link AutopilotMode#CRUISE} aims: far enough that the braking curve never
     * slows her for it, so she flies at the throttle's share of cruising speed.
     */
    static final double CRUISE_LOOKAHEAD_METRES = 400.0;

    private final AutopilotOrder order;
    private long tokenId;
    private Optional<WorldVector> cruiseHeading = Optional.empty();
    private double cruiseHeight;
    private final Optional<AutopilotTarget> target;
    private Optional<WorldPoint> holdPoint = Optional.empty();
    private Optional<WorldPoint> arrivalPoint = Optional.empty();
    private Optional<WorldPoint> lostPoint = Optional.empty();
    private boolean arrived;
    private double braking;
    private AutopilotStatus status;
    private Optional<WorldPoint> destination = Optional.empty();
    private OptionalDouble distance = OptionalDouble.empty();
    private OptionalDouble bearing = OptionalDouble.empty();
    private OptionalDouble eta = OptionalDouble.empty();

    AutopilotRun(AutopilotOrder order, long tokenId, Optional<AutopilotTarget> target) {
        this.order = Objects.requireNonNull(order, "order");
        this.target = Objects.requireNonNull(target, "target");
        if (order.mode() == AutopilotMode.OFF) {
            throw new IllegalArgumentException("an engagement cannot be OFF");
        }
        if (order.mode().needsTarget() != target.isPresent()) {
            throw new IllegalArgumentException(order.mode() + " needs a target exactly when it flies relative to one");
        }
        this.tokenId = tokenId;
        this.status = order.mode() == AutopilotMode.HOLD ? AutopilotStatus.HOLDING : AutopilotStatus.EN_ROUTE;
    }

    AutopilotOrder order() {
        return order;
    }

    long tokenId() {
        return tokenId;
    }

    /**
     * Carries this engagement over to the token its station's lease was handed to (ADR-0091): the same
     * order and the same latched points, flown on the successor's authority.
     *
     * @param successor the new token
     */
    void rebind(long successor) {
        this.tokenId = successor;
    }

    /**
     * One tick: where to fly, and the stick that flies there.
     *
     * @param kinematics the tick's bound physics view
     * @param throttle the Helm's throttle
     * @param gains the Helm's gains
     * @param fixes where the target is believed to be
     * @param lastSolution the ship's last committed propulsion answer: which thrusters are working,
     *     and so how hard she can brake
     * @param now the solving tick
     * @return the stick
     */
    HelmIntent step(
            ShipKinematics kinematics,
            HelmThrottle throttle,
            AssistGains gains,
            AutopilotTargetFixes fixes,
            Optional<PropulsionSolution> lastSolution,
            TickStamp now) {
        ShipFrame frame = kinematics.frame();
        WorldPoint here = WaypointGeometry.shipPosition(frame);
        AutopilotGuidance.Leg leg;
        boolean lost = false;
        switch (order.mode()) {
            case HOLD -> {
                if (holdPoint.isEmpty()) {
                    holdPoint = Optional.of(here);
                }
                leg = AutopilotGuidance.Leg.holding(holdPoint.orElseThrow());
            }
            case GOTO -> leg = AutopilotGuidance.Leg.toPoint(order.waypoint().orElseThrow());
            case CRUISE -> {
                if (cruiseHeading.isEmpty()) {
                    // Her bow across the horizontal when the mode engaged, and the height she had.
                    WorldVector bow = frame.toWorld(FlightController.FORWARD);
                    WorldVector level = new WorldVector(bow.x(), 0.0, bow.z());
                    cruiseHeading = Optional.of(level.length() < 1.0e-6
                            ? new WorldVector(0.0, 0.0, 1.0)
                            : level.scaled(1.0 / level.length()));
                    cruiseHeight = here.y();
                }
                WorldVector heading = cruiseHeading.orElseThrow();
                WorldPoint ahead = new WorldPoint(here.x() + heading.x() * CRUISE_LOOKAHEAD_METRES, cruiseHeight,
                        here.z() + heading.z() * CRUISE_LOOKAHEAD_METRES);
                leg = new AutopilotGuidance.Leg(ahead, WorldVector.ZERO, Optional.of(ahead), false);
            }
            case APPROACH, FOLLOW -> {
                Optional<NavFix> fix = fixes.fixOf(target.orElseThrow(), now);
                if (fix.isEmpty()) {
                    lost = true;
                    if (lostPoint.isEmpty()) {
                        lostPoint = Optional.of(arrivalPoint.orElse(here));
                    }
                    leg = AutopilotGuidance.Leg.holding(lostPoint.orElseThrow());
                } else {
                    lostPoint = Optional.empty();
                    NavFix believed = fix.get();
                    // ADR-0087: an order may hold its target off her bow, to bring a broadside to bear;
                    // zero, every order before it, faces the target itself.
                    Optional<WorldPoint> face = Optional.of(WaypointGeometry.facePointForAspect(
                            frame, believed.position(), order.aspectDegrees()));
                    if (order.mode() == AutopilotMode.APPROACH) {
                        WorldPoint stand = arrivalPoint.orElseGet(
                                () -> standoffPoint(frame, believed.position(), order.standoffMetres()));
                        leg = new AutopilotGuidance.Leg(stand, WorldVector.ZERO, face, false);
                    } else {
                        leg = new AutopilotGuidance.Leg(
                                standoffPoint(frame, believed.position(), order.standoffMetres()),
                                believed.velocity(), face, false);
                    }
                }
            }
            default -> throw new IllegalStateException("an engagement cannot be " + order.mode());
        }
        WorldVector velocity = kinematics.linearVelocityMetresPerSecond();
        AutopilotGuidance.Steer steer = AutopilotGuidance.steer(
                leg, frame, velocity, throttle, brakingCapacity(kinematics, leg, lastSolution), gains);
        double tolerance = AutopilotGuidance.ARRIVAL_TOLERANCE_METRES;
        if (steer.withinTolerance()) {
            arrived = true;
        } else if (steer.distanceMetres() > ARRIVAL_HYSTERESIS * tolerance) {
            arrived = false;
        }
        if (arrived && order.mode() == AutopilotMode.APPROACH && !lost && arrivalPoint.isEmpty()) {
            // Arrived: stop here, rather than chase every drift of the contact's belief.
            arrivalPoint = Optional.of(leg.destination());
        }
        status = statusOf(throttle, lost, steer);
        braking = steer.brakingMetresPerSecondSquared();
        destination = Optional.of(leg.destination());
        distance = OptionalDouble.of(steer.distanceMetres());
        bearing = WaypointGeometry.bearingDegrees(frame, leg.destination());
        eta = steer.etaSeconds();
        return steer.intent();
    }

    /**
     * How hard she can brake this tick: what her working thrusters push against her motion, from the
     * allocator's own last answer. Before the first answer the stick alone plans the curve.
     */
    private static double brakingCapacity(
            ShipKinematics kinematics, AutopilotGuidance.Leg leg, Optional<PropulsionSolution> lastSolution) {
        if (lastSolution.isEmpty() || !lastSolution.get().ship().equals(kinematics.ship())) {
            return Double.POSITIVE_INFINITY;
        }
        WorldVector brake = AutopilotGuidance.brakingDirection(
                leg, kinematics.frame(), kinematics.linearVelocityMetresPerSecond());
        if (brake.length() == 0.0) {
            return Double.POSITIVE_INFINITY;
        }
        return AutopilotGuidance.achievableAcceleration(lastSolution.get(),
                WaypointGeometry.onShipAxes(kinematics.frame(), brake), kinematics.mass().massKg());
    }

    private AutopilotStatus statusOf(HelmThrottle throttle, boolean lost, AutopilotGuidance.Steer steer) {
        if (lost) {
            return AutopilotStatus.TARGET_LOST;
        }
        if (!throttle.open()) {
            return AutopilotStatus.NO_THRUST;
        }
        return switch (order.mode()) {
            case HOLD -> AutopilotStatus.HOLDING;
            case FOLLOW -> steer.distanceMetres() <= ARRIVAL_HYSTERESIS * AutopilotGuidance.ARRIVAL_TOLERANCE_METRES
                    ? AutopilotStatus.TRACKING
                    : AutopilotStatus.EN_ROUTE;
            default -> arrived ? AutopilotStatus.ARRIVED : AutopilotStatus.EN_ROUTE;
        };
    }

    /**
     * Where to stand off from a target: at its height, on her side of it, the standoff away across
     * the horizontal. Alongside rather than along the line of sight, because a hull that closed along
     * a descending line would stop under its target rather than beside it.
     */
    static WorldPoint standoffPoint(ShipFrame frame, WorldPoint target, double standoffMetres) {
        WorldVector away = WaypointGeometry.shipPosition(frame).minus(target);
        WorldVector across = new WorldVector(away.x(), 0.0, away.z());
        double length = across.length();
        if (length < 1.0e-6) {
            // Straight above or below it: stand off astern of her own bow.
            WorldVector bow = frame.toWorld(FlightController.FORWARD);
            across = new WorldVector(-bow.x(), 0.0, -bow.z());
            length = across.length();
            if (length < 1.0e-6) {
                across = new WorldVector(0.0, 0.0, -1.0);
                length = 1.0;
            }
        }
        return target.plus(across.scaled(standoffMetres / length));
    }

    /**
     * What this engagement looks like this tick.
     *
     * @param lastRelease why the previous engagement ended, carried for the console
     * @return the view
     */
    AutopilotView view(Optional<AutopilotRelease> lastRelease) {
        return new AutopilotView(order.mode(), status, destination, distance, bearing, eta, target,
                order.standoffMetres(), lastRelease, braking);
    }
}
