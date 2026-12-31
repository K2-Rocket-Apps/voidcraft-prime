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
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.helm.HullOutline;
import dev.voidcraft.model.helm.InterceptAim;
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

    /** The fastest ORBIT goes round (ADR-0093): quick enough to be a hard target, slow enough to shoot from. */
    static final double ORBIT_MAX_METRES_PER_SECOND = 30.0;

    /**
     * How far ahead of her a {@link AutopilotMode#CRUISE} aims: far enough that the braking curve never
     * slows her for it, so she flies at the throttle's share of cruising speed.
     */
    static final double CRUISE_LOOKAHEAD_METRES = 400.0;

    private final AutopilotOrder order;
    private long tokenId;
    private Optional<WorldVector> cruiseHeading = Optional.empty();
    private double cruiseHeight;
    private Optional<AutopilotTarget> target;
    private Optional<WorldPoint> holdPoint = Optional.empty();
    private Optional<WorldPoint> arrivalPoint = Optional.empty();
    private Optional<WorldPoint> lostPoint = Optional.empty();
    private boolean arrived;
    private double braking;
    private AutopilotStatus status;
    private Optional<WorldPoint> destination = Optional.empty();
    /** Which way ORBIT goes round, +1 or -1, chosen on its first step; 0 until then. */
    private int orbitSense;
    /** The height ORBIT flies at: hers when it engaged. */
    private OptionalDouble orbitHeight = OptionalDouble.empty();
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
     * Re-aims an APPROACH or FOLLOW at the same ship as another seat knows it: a kept course handed back to the
     * crew is flown on their seat's picture, not the server seat's that has closed (task #55).
     *
     * @param next the seat and contact to fly relative to now
     */
    void retarget(AutopilotTarget next) {
        Objects.requireNonNull(next, "next");
        if (!order.mode().needsTarget()) {
            throw new IllegalStateException(order.mode() + " flies relative to no target");
        }
        this.target = Optional.of(next);
        this.lostPoint = Optional.empty();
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
        // ADR-0095: her own box, so a standoff is the clear space between two hulls rather than between two points.
        Optional<HullBox> own = order.mode().needsTarget() ? fixes.hullOf(kinematics.ship().ship()) : Optional.empty();
        switch (order.mode()) {
            case HOLD -> {
                if (holdPoint.isEmpty()) {
                    holdPoint = Optional.of(here);
                }
                leg = AutopilotGuidance.Leg.holding(holdPoint.orElseThrow());
            }
            case GOTO -> leg = AutopilotGuidance.Leg.toPoint(order.waypoint().orElseThrow());
            case INTERCEPT -> {
                // ADR-0181: the planet runtime's solved aim point on the body's predicted track, flown with her bow on
                // the course at the interception's cruise. With no aim she holds and says so.
                Optional<InterceptAim> aim = fixes.interceptOf(kinematics.ship().ship(), now);
                if (aim.isEmpty()) {
                    lost = true;
                    if (lostPoint.isEmpty()) {
                        lostPoint = Optional.of(here);
                    }
                    leg = AutopilotGuidance.Leg.holding(lostPoint.orElseThrow());
                } else {
                    lostPoint = Optional.empty();
                    // Passed by the solved crossing's time, not stopped on: the line sweeps over her at any speed.
                    java.util.OptionalDouble left = aim.get().arriveByTick().isPresent()
                            ? java.util.OptionalDouble.of((aim.get().arriveByTick().getAsLong() - now.tick()) / 20.0)
                            : java.util.OptionalDouble.empty();
                    leg = new AutopilotGuidance.Leg(aim.get().aim(), WorldVector.ZERO, Optional.empty(), true,
                            aim.get().cruiseMetresPerSecond(), left);
                }
            }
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
            case APPROACH, FOLLOW, ORBIT -> {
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
                                () -> standoffPoint(frame, believed, order.standoffMetres(), own));
                        leg = new AutopilotGuidance.Leg(stand, WorldVector.ZERO, face, false);
                    } else if (order.mode() == AutopilotMode.ORBIT) {
                        leg = orbitLeg(kinematics, believed, face,
                                gains.stickLinearMetresPerSecondSquared() * throttle.fraction(), lastSolution, own);
                    } else {
                        leg = new AutopilotGuidance.Leg(standoffPoint(frame, believed, order.standoffMetres(), own),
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
            case FOLLOW, ORBIT -> steer.distanceMetres()
                    <= ARRIVAL_HYSTERESIS * AutopilotGuidance.ARRIVAL_TOLERANCE_METRES
                    ? AutopilotStatus.TRACKING
                    : AutopilotStatus.EN_ROUTE;
            default -> arrived ? AutopilotStatus.ARRIVED : AutopilotStatus.EN_ROUTE;
        };
    }

    /**
     * ORBIT's leg (ADR-0093): hold the nearest point of the circle round the target, moving along it. The
     * destination is where she would be on the circle, at the height she engaged at, so any radial error is flown
     * out; the destination's velocity is the target's own plus the circle's tangent at the orbit's speed, so
     * she arrives on the circle already going round it and never stops. Which way round is chosen once, the
     * way she is already moving, so an order given mid-turn does not reverse her.
     *
     * <p>ADR-0095: the circle is drawn round the target's hull box and kept the standoff clear of it, her own
     * box included, so round a long hull it is a rounded oblong rather than a circle through her.
     *
     * @param kinematics her physics view this tick
     * @param lateralAuthority the stick's full acceleration at the throttle, m/s²
     * @param lastSolution the allocator's last answer, for what her thrusters can pull toward the centre
     * @param own her own hull box, when measured
     */
    private AutopilotGuidance.Leg orbitLeg(ShipKinematics kinematics, NavFix believed, Optional<WorldPoint> face,
            double lateralAuthority, Optional<PropulsionSolution> lastSolution, Optional<HullBox> own) {
        ShipFrame frame = kinematics.frame();
        WorldVector velocity = kinematics.linearVelocityMetresPerSecond();
        WorldPoint here = WaypointGeometry.shipPosition(frame);
        WorldPoint centre = believed.hull().map(HullBox::centre).orElse(believed.position());
        if (orbitHeight.isEmpty()) {
            // The circle is flown at the height she had when it engaged: a contact's believed height is the
            // coarsest thing a seat knows about it, and a circle at a guessed height flew her into the ground.
            // ADR-0095: but never below a measured hull's believed position, which is what her weapons are
            // laid on. Hover holds her level, and a turret laid within a few degrees of her bow cannot reach a
            // capital hull's centre 85 m above her; level with it, it can. A target below her leaves her where
            // she was.
            double engaged = here.y();
            orbitHeight = OptionalDouble.of(believed.hull().isPresent()
                    ? Math.max(engaged, believed.position().y())
                    : engaged);
        }
        WorldVector ownOffset = own.map(box -> level(box.centre().minus(here))).orElse(WorldVector.ZERO);
        WorldVector radial = horizontalUnit(frame, here.plus(ownOffset).minus(centre));
        // ADR-0095 Amendment 1: round a hull the seat has been shown, the circle clears the plating at her height.
        double radius = believed.outline().isPresent()
                ? outlineRadius(radial, orbitHeight.getAsDouble(), order.standoffMetres(),
                        believed.hull().orElseThrow(),
                        believed.outline().orElseThrow(), own)
                : clearRadius(radial, order.standoffMetres(), believed.hull(), own);
        WorldPoint beside = centre.plus(radial.scaled(radius)).plus(ownOffset.scaled(-1.0));
        WorldPoint onCircle = new WorldPoint(beside.x(), orbitHeight.getAsDouble(), beside.z());
        WorldVector tangent = new WorldVector(-radial.z(), 0.0, radial.x());
        if (orbitSense == 0) {
            WorldVector relative = velocity.minus(believed.velocity());
            orbitSense = relative.x() * tangent.x() + relative.z() * tangent.z() < 0.0 ? -1 : 1;
        }
        // As fast as what her own thrusters can pull her toward the centre will hold her on the circle: the
        // stick's figure alone flung a hull with weak side thrust hundreds of metres off it.
        double centripetal = lateralAuthority;
        if (lastSolution.isPresent() && lastSolution.get().ship().equals(kinematics.ship())) {
            centripetal = Math.min(centripetal, AutopilotGuidance.achievableAcceleration(lastSolution.get(),
                    WaypointGeometry.onShipAxes(frame, radial.scaled(-1.0)), kinematics.mass().massKg()));
        }
        double speed = orbitSpeed(radius, centripetal);
        WorldVector along = tangent.scaled(orbitSense * speed);
        WorldVector level = new WorldVector(believed.velocity().x(), 0.0, believed.velocity().z());
        return new AutopilotGuidance.Leg(onCircle, level.plus(along), face, false);
    }

    /**
     * How fast to go round a circle: as fast as half the given acceleration holds her on it
     * ({@code v = sqrt(a r / 2)}), and no faster than {@link #ORBIT_MAX_METRES_PER_SECOND}.
     *
     * @param radiusMetres the circle's radius
     * @param lateralAuthority the acceleration toward the centre she can make, m/s²
     * @return m/s
     */
    static double orbitSpeed(double radiusMetres, double lateralAuthority) {
        if (!(lateralAuthority > 0.0)) {
            return 0.0;
        }
        double held = Math.sqrt(0.5 * lateralAuthority * radiusMetres);
        return Math.min(ORBIT_MAX_METRES_PER_SECOND, held);
    }

    /**
     * Where to stand off from a target: at its height, on her side of it, the standoff away across
     * the horizontal. Alongside rather than along the line of sight, because a hull that closed along
     * a descending line would stop under its target rather than beside it.
     */
    static WorldPoint standoffPoint(ShipFrame frame, WorldPoint target, double standoffMetres) {
        WorldVector across = horizontalUnit(frame, WaypointGeometry.shipPosition(frame).minus(target));
        return target.plus(across.scaled(standoffMetres));
    }

    /**
     * Where to stand off from a target measured hull to hull (ADR-0095): the standoff is the clear space
     * between the target's box and hers along the horizontal line between them, so she stops that far off the
     * USS Cosco's skin rather than that far from a point well inside it. With neither box it is
     * {@link #standoffPoint(ShipFrame, WorldPoint, double)}.
     *
     * @param frame her frame
     * @param target the believed target, with its box when measured
     * @param standoffMetres the clear space wanted
     * @param own her own box, when measured
     * @return where her position should be
     */
    static WorldPoint standoffPoint(ShipFrame frame, NavFix target, double standoffMetres, Optional<HullBox> own) {
        WorldPoint here = WaypointGeometry.shipPosition(frame);
        WorldPoint centre = target.hull().map(HullBox::centre).orElse(target.position());
        WorldVector ownOffset = own.map(box -> level(box.centre().minus(here))).orElse(WorldVector.ZERO);
        WorldVector across = horizontalUnit(frame, here.plus(ownOffset).minus(centre));
        double radius = clearRadius(across, standoffMetres, target.hull(), own);
        return centre.plus(across.scaled(radius)).plus(ownOffset.scaled(-1.0));
    }

    /**
     * How far apart two hulls' centres stand along a horizontal line for the standoff to lie clear between
     * their boxes: the standoff, plus how far the target's box reaches toward her, plus how far hers reaches
     * back toward it.
     *
     * @param away a unit horizontal direction from the target toward her
     * @param standoffMetres the clear space wanted
     * @param target the target's box, when measured
     * @param own hers, when measured
     * @return metres between the boxes' centres
     */
    static double clearRadius(WorldVector away, double standoffMetres, Optional<HullBox> target,
            Optional<HullBox> own) {
        return standoffMetres + target.map(box -> box.reach(away)).orElse(0.0)
                + own.map(box -> box.reach(away.scaled(-1.0))).orElse(0.0);
    }

    /** Clearance kept over a cell's and her own extent across and above her line, metres. */
    static final double OUTLINE_MARGIN_METRES = 2.0;

    /**
     * The share of the standoff a cell beside her line may lie within and still count: her look-ahead along the
     * circle, so plating she would circle on into is stood off before she is beside it. Measured on the Cosco
     * (ADR-0095 Amendment 1): the whole standoff clears nearly her whole box again, and half keeps her in reach.
     */
    static final double OUTLINE_LOOKAHEAD = 0.5;

    /**
     * ADR-0095 Amendment 1: how far from a target's box centre, along a level direction, a circle at a given
     * height clears the plating the seat was shown (its outline). It is the farthest shell cell, out to its corner,
     * that lies above or below her line within her own half-height, and across it within her own half-beam and half
     * the standoff (so plating she would circle on into counts before she is beside it). Each test allows the cell's
     * corner, since a cell turned with its hull reaches that far, and {@value #OUTLINE_MARGIN_METRES} m. The
     * standoff and her own reach back are added. A cell she would pass above, below or well beside is no reason to
     * stand off; with none near her line the circle comes in to the standoff from the centre. An outline with no
     * cells is a failed scan, not an empty hull, and the circle is the box's. Every cell is visited once: at most
     * {@link HullOutline#MAX_CELLS}.
     *
     * @param away the level unit direction from the target's centre to her
     * @param height the circle's height, world y
     * @param standoffMetres the clear space wanted
     * @param target the target's box, which the outline is about
     * @param outline the target's outline
     * @param own her own box, when measured
     * @return the circle's radius in that direction, metres
     */
    static double outlineRadius(WorldVector away, double height, double standoffMetres, HullBox target,
            HullOutline outline, Optional<HullBox> own) {
        if (outline.cells() == 0) {
            return clearRadius(away, standoffMetres, Optional.of(target), own);
        }
        double corner = outline.cellMetres() / 2.0 * Math.sqrt(3.0);
        WorldVector across = new WorldVector(-away.z(), 0.0, away.x());
        double ownUp = own.map(box -> box.reach(new WorldVector(0.0, 1.0, 0.0))).orElse(0.0);
        double ownAcross = own.map(box -> box.reach(across)).orElse(0.0);
        double above = corner + ownUp + OUTLINE_MARGIN_METRES;
        double beside = corner + ownAcross + OUTLINE_LOOKAHEAD * standoffMetres + OUTLINE_MARGIN_METRES;
        double rise = height - target.centre().y();
        double farthest = 0.0;
        for (int cell = 0; cell < outline.cells(); cell++) {
            WorldVector offset = target.axes().toWorld(outline.offset(cell));
            if (Math.abs(offset.y() - rise) > above) {
                continue;
            }
            double along = offset.x() * away.x() + offset.z() * away.z();
            double off = Math.abs(offset.x() * across.x() + offset.z() * across.z());
            if (off > beside) {
                continue;
            }
            farthest = Math.max(farthest, along + corner);
        }
        return farthest + standoffMetres + own.map(box -> box.reach(away.scaled(-1.0))).orElse(0.0);
    }

    /** The horizontal unit direction of {@code away}; straight above or below, astern of her own bow. */
    private static WorldVector horizontalUnit(ShipFrame frame, WorldVector away) {
        WorldVector across = level(away);
        double length = across.length();
        if (length < 1.0e-6) {
            // Straight above or below it: stand off astern of her own bow.
            WorldVector bow = frame.toWorld(FlightController.FORWARD);
            across = new WorldVector(-bow.x(), 0.0, -bow.z());
            length = across.length();
            if (length < 1.0e-6) {
                return new WorldVector(0.0, 0.0, -1.0);
            }
        }
        return across.scaled(1.0 / length);
    }

    private static WorldVector level(WorldVector vector) {
        return new WorldVector(vector.x(), 0.0, vector.z());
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
