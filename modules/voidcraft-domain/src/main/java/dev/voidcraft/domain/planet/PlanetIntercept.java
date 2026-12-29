package dev.voidcraft.domain.planet;

import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

/**
 * ADR-0181: the planetary interception a hull flies to enter a body's orbit. Pure and bounded: it reads the body's
 * predicted frame (the ephemeris is a pure function of the tick, so a future frame is as exact as the present one),
 * the hull's position and velocity in {@code voidcraft:space}, and what her working thrusters can give her, and answers
 * where she must be and when, or that she cannot get there.
 *
 * <p><b>One frame.</b> Everything here is in the space dimension's own axes, the one frame in which both the hull
 * (dynamic, flown by Valkyrien Skies) and the body (kinematic, on its ephemeris) are simulated. A body moves through
 * that frame at its compressed orbital speed (Earth about 783 m/s, Mars 636 m/s, Luna up to about 1.7 km/s with
 * Earth's own motion) while a hull's autopilot cruises at {@link #INTERCEPT_CRUISE_METRES_PER_SECOND}, so a hull does
 * not chase a body: she flies onto the body's predicted track ahead of it and its capture volume reaches her. That is a
 * real interception in one frame, with nothing moved but by her own thrust.
 *
 * <p><b>The capture volume.</b> Capture is the hull's anchor crossing the capture height above the body's rotating cube
 * ({@link PlanetApproach#captureHeight}), measured in body axes at the binding's surface scale, exactly as
 * {@link PlanetApproach#advance} classifies it. The cube's inscribed sphere (radius {@code (R + capture) * scale} in
 * space metres) lies inside that volume whatever the cube's spin, so planning on it is conservative; the exact
 * crossing is predicted on the cube itself ({@link #ticksToCapture}).
 *
 * <p><b>Reachability.</b> From rest a hull with planning acceleration {@code a} and cruise {@code v} covers
 * {@code a t^2 / 2} until cruise and {@code v t - v^2 / (2a)} after; her present speed is first cancelled, which is
 * conservative whichever way she is moving. The earliest tick at which the aim point (inside the inscribed sphere, at
 * the dimension's usable height) is within reach is found by Lipschitz stepping: the gap can shrink no faster than the
 * body's speed bound plus her cruise, so the scan advances by the gap over that rate and never steps over a window. A
 * whole orbit is scanned in at most a few hundred evaluations.
 */
public final class PlanetIntercept {
    /** The fastest the interception autopilot flies: inside the crew-gravity envelope measured to 250 m/s (#513). */
    public static final double INTERCEPT_CRUISE_METRES_PER_SECOND = 100.0;
    /** The share of the hull's achievable acceleration a plan counts on (the guidance law's own braking share). */
    public static final double PLANNING_SHARE = 0.5;

    /** How far past the earliest reachable crossing the solver looks for one with more slack (30 s). */
    static final long SLACK_WINDOW_TICKS = 600;

    /** Its step: 1 s, so at most 30 more evaluations a solve. */
    static final long SLACK_STEP_TICKS = 20;
    /**
     * How deep inside the capture cube's surface, along her ray from the centre, the aim point lies, as a share of the
     * inscribed radius, at most {@link #AIM_DEPTH_METRES}: past the line by a margin, not deep into a body 190 km in
     * radius (Earth's 15% would be 29 km; seen live, a hull 3 km outside was refused as unable to fly 32 km).
     */
    public static final double AIM_SHARE = 0.15;
    /** The deepest the aim point lies inside the capture surface, in space metres. */
    public static final double AIM_DEPTH_METRES = 2_000;
    /** The fastest a capture cube's surface moves along a fixed ray, per radian turned, over its inscribed radius. */
    static final double SURFACE_SWEEP = 3.0;
    /** The longest interception planned: a quarter of a game day. Beyond it the request is refused by name. */
    public static final long HORIZON_TICKS = 6_000;
    /** Below this planning acceleration a hull is not able to manoeuvre at all. */
    public static final double MIN_ACCELERATION = 0.01;
    /** Hard cap on scan evaluations (a backstop: Lipschitz stepping needs far fewer). */
    static final int MAX_EVALUATIONS = 4_096;
    private static final double TICKS_PER_SECOND = 20;

    private PlanetIntercept() { }

    /** A body's predicted frame at a tick, and a bound on how fast its centre moves in space. */
    public interface Track {
        /** @return the body's frame at that tick, empty when it cannot be evaluated */
        Optional<BodyFrame> at(long tick);

        /** @return an upper bound on the speed of the body's centre through space, metres a second */
        double speedBound();
    }

    /** What her working thrusters give her now: the acceleration she can make along her bow, and her cruise. */
    public record Capability(double accelerationMetresPerSecondSquared, double cruiseMetresPerSecond) {
        public Capability {
            if (!Double.isFinite(accelerationMetresPerSecondSquared) || accelerationMetresPerSecondSquared < 0
                    || !Double.isFinite(cruiseMetresPerSecond) || cruiseMetresPerSecond <= 0) {
                throw new IllegalArgumentException("invalid interception capability");
            }
        }

        /** @return the acceleration a plan counts on */
        public double planning() { return PLANNING_SHARE * accelerationMetresPerSecondSquared; }
    }

    /** The usable height of the space dimension: an aim point is put between these. */
    public record Band(double minY, double maxY) {
        public Band {
            if (!(maxY > minY)) { throw new IllegalArgumentException("empty band"); }
        }
    }

    public enum Verdict {
        /** On her way: an interception exists and the aim point is set. */
        INTERCEPTING,
        /** Already inside the capture volume. */
        CAPTURING,
        /** Her thrusters cannot move her (destroyed, unpowered, or none point anywhere useful). */
        NO_THRUST,
        /** No interception she can fly exists within {@link #HORIZON_TICKS}. */
        UNREACHABLE,
        /** The body's frame could not be evaluated. */
        NO_BODY
    }

    /**
     * One solve.
     *
     * @param verdict what was decided
     * @param interceptTick when the aim point and the body's aim zone coincide; the solve tick when none
     * @param aim the world point she flies to, present while {@link Verdict#INTERCEPTING}
     * @param distanceToBoundary her distance to the capture boundary now, in space metres (zero inside)
     * @param closing how fast that distance is shrinking, m/s (inertial, the body's spin excluded)
     * @param relativeSpeed her speed relative to the body's centre, m/s
     * @param etaSeconds seconds to the planned interception, empty when there is none
     * @param planningAcceleration the acceleration the plan counted on, m/s^2
     */
    public record Plan(Verdict verdict, long interceptTick, Optional<WorldPoint> aim, double distanceToBoundary,
            double closing, double relativeSpeed, OptionalDouble etaSeconds, double planningAcceleration) {
        public Plan {
            Objects.requireNonNull(verdict, "verdict");
            Objects.requireNonNull(aim, "aim");
            Objects.requireNonNull(etaSeconds, "etaSeconds");
            if ((verdict == Verdict.INTERCEPTING) != aim.isPresent()) {
                throw new IllegalArgumentException("an aim point exists exactly while intercepting");
            }
        }

        public boolean feasible() { return verdict == Verdict.INTERCEPTING || verdict == Verdict.CAPTURING; }
    }

    /** @return the inscribed capture sphere's radius in space metres */
    public static double captureRadius(PlanetBinding binding) {
        Objects.requireNonNull(binding, "binding");
        return (binding.radiusMetres() + PlanetApproach.captureHeight(binding)) * PlanetTransforms.spaceScale(binding);
    }

    /** @return the distance a hull from rest covers in {@code seconds} with planning acceleration and cruise */
    static double reach(double seconds, double acceleration, double cruise) {
        if (!(seconds > 0) || !(acceleration > 0)) { return 0; }
        double toCruise = cruise / acceleration;
        if (seconds <= toCruise) { return 0.5 * acceleration * seconds * seconds; }
        return cruise * seconds - cruise * cruise / (2 * acceleration);
    }

    /** As {@link #reach}, after first cancelling a present speed (conservative in every direction). */
    static double reachFrom(double seconds, double speed, double acceleration, double cruise) {
        if (!(acceleration > 0)) { return 0; }
        double stop = speed / acceleration;
        return Math.max(0, reach(seconds - stop, acceleration, cruise) - speed * speed / (2 * acceleration));
    }

    /**
     * Solves the interception from now.
     *
     * @param binding the body's frozen binding
     * @param track the body's predicted frames
     * @param position her anchor in space
     * @param velocity her velocity in space, m/s
     * @param capability what her thrusters give her
     * @param band the usable height of the dimension
     * @param now the solving tick
     * @return the plan
     */
    public static Plan solve(PlanetBinding binding, Track track, WorldPoint position, WorldVector velocity,
            Capability capability, Band band, long now) {
        Objects.requireNonNull(binding, "binding");
        Objects.requireNonNull(track, "track");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(band, "band");
        Optional<BodyFrame> current = track.at(now);
        if (current.isEmpty()) {
            return new Plan(Verdict.NO_BODY, now, Optional.empty(), Double.NaN, 0, 0, OptionalDouble.empty(), 0);
        }
        BodyFrame body = current.orElseThrow();
        double boundary = boundaryDistance(binding, body, position);
        WorldVector relative = velocity.minus(body.linearVelocity());
        WorldVector offset = position.minus(body.centre());
        double range = offset.length();
        double closing = range > 1e-9 ? -relative.dot(offset) / range : 0;
        double relativeSpeed = relative.length();
        if (boundary <= 0) {
            return new Plan(Verdict.CAPTURING, now, Optional.empty(), 0, closing, relativeSpeed,
                    OptionalDouble.of(0), capability.planning());
        }
        double acceleration = capability.planning();
        if (acceleration < MIN_ACCELERATION) {
            return new Plan(Verdict.NO_THRUST, now, Optional.empty(), boundary, closing, relativeSpeed,
                    OptionalDouble.empty(), acceleration);
        }
        double cruise = capability.cruiseMetresPerSecond();
        double radius = captureRadius(binding);
        double depth = Math.min(AIM_SHARE * radius, AIM_DEPTH_METRES);
        // The gap shrinks no faster than the body moves, she flies, and the cube's surface sweeps along her ray.
        // That surface stands at H / |u|max for the body-frame direction u of her ray, which changes by at most
        // H |du| / |u|max^2 (|u|max is never under 1 / sqrt(3)); u turns with the spin (|du| <= w dt) and as the
        // centre moves across her ray (|du| <= v dt / range, with H / |u|max <= range and <= sqrt(3) H): at most
        // 3 H w plus sqrt(3) v. Found by independent review: the second term was missing.
        double spin = SURFACE_SWEEP * radius * body.angularVelocity().length();
        double rate = Math.max(1e-3, track.speedBound() * (1 + Math.sqrt(3)) + cruise + spin);
        double speed = velocity.length();
        long tick = now;
        for (int evaluations = 0; evaluations < MAX_EVALUATIONS && tick - now <= HORIZON_TICKS; evaluations++) {
            Optional<BodyFrame> frame = tick == now ? current : track.at(tick);
            if (frame.isEmpty()) {
                return new Plan(Verdict.NO_BODY, now, Optional.empty(), boundary, closing, relativeSpeed,
                        OptionalDouble.empty(), acceleration);
            }
            double seconds = (tick - now) / TICKS_PER_SECOND;
            // The capture volume is the rotating cube, not its inscribed sphere: along her ray from the centre its
            // surface stands as far out as the cube's orientation at that tick puts it (up to sqrt(3) times as far).
            double aimRadius = surfaceRange(binding, frame.orElseThrow(), position, radius) - depth;
            Optional<WorldPoint> aim = aimPoint(frame.orElseThrow().centre(), position, aimRadius, band);
            double gap = aim.isEmpty() ? aimRadius
                    : aim.orElseThrow().distanceTo(position) - reachFrom(seconds, speed, acceleration, cruise);
            if (aim.isPresent() && gap <= 0) {
                // The earliest crossing she can reach leaves her no slack at all: a turn, or a burn that comes up short
                // of the plan, and the line passes her (seen live at Luna). Of the crossings in the next half minute
                // she can also reach, the one asking the smallest share of her reach is flown.
                long best = tick;
                Optional<WorldPoint> bestAim = aim;
                double bestShare = aim.orElseThrow().distanceTo(position)
                        / Math.max(1e-9, reachFrom(seconds, speed, acceleration, cruise));
                for (long later = tick + SLACK_STEP_TICKS; later <= tick + SLACK_WINDOW_TICKS
                        && later - now <= HORIZON_TICKS && evaluations < MAX_EVALUATIONS; later += SLACK_STEP_TICKS) {
                    evaluations++;
                    Optional<BodyFrame> then = track.at(later);
                    if (then.isEmpty()) { break; }
                    double after = (later - now) / TICKS_PER_SECOND;
                    Optional<WorldPoint> other = aimPoint(then.orElseThrow().centre(), position,
                            surfaceRange(binding, then.orElseThrow(), position, radius) - depth, band);
                    if (other.isEmpty()) { continue; }
                    double share = other.orElseThrow().distanceTo(position)
                            / Math.max(1e-9, reachFrom(after, speed, acceleration, cruise));
                    if (share < bestShare) { best = later; bestAim = other; bestShare = share; }
                }
                return new Plan(Verdict.INTERCEPTING, best, bestAim, boundary, closing, relativeSpeed,
                        OptionalDouble.of((best - now) / TICKS_PER_SECOND), acceleration);
            }
            // Stepping by gap / rate therefore cannot skip a window.
            long step = Math.max(1, (long) Math.floor(TICKS_PER_SECOND * gap / rate));
            tick += step;
        }
        return new Plan(Verdict.UNREACHABLE, now, Optional.empty(), boundary, closing, relativeSpeed,
                OptionalDouble.empty(), acceleration);
    }

    /**
     * The point she flies to for a body centred at {@code centre}: on the line from the centre toward her, {@code
     * radius} from it, at her own height or the band's nearest the centre. Empty when the band cannot reach the sphere
     * at all.
     */
    static Optional<WorldPoint> aimPoint(WorldPoint centre, WorldPoint from, double radius, Band band) {
        // At her own height when the sphere reaches it there (no climb or descent to fly: a vertical leg is off her bow
        // and keeps her mains out of the burn, ADR-0181), else the band's height nearest the centre.
        double own = Math.max(band.minY(), Math.min(band.maxY(), from.y()));
        double y = Math.abs(own - centre.y()) < 0.5 * radius ? own
                : Math.max(band.minY(), Math.min(band.maxY(), centre.y()));
        double dy = y - centre.y();
        if (Math.abs(dy) >= radius) { return Optional.empty(); }
        double horizontal = Math.sqrt(radius * radius - dy * dy);
        double dx = from.x() - centre.x();
        double dz = from.z() - centre.z();
        double across = Math.hypot(dx, dz);
        if (across < 1e-6) { return Optional.of(new WorldPoint(centre.x(), y, centre.z())); }
        double take = Math.min(horizontal, across);
        return Optional.of(new WorldPoint(centre.x() + dx / across * take, y, centre.z() + dz / across * take));
    }

    /**
     * How far from the body's centre the capture cube's surface stands along the ray toward {@code position}, in space
     * metres, at the orientation {@code body} gives it: the Chebyshev norm scales with distance along a ray, so the
     * surface lies where it reaches the capture height. At least {@code inscribed}, at most sqrt(3) times it.
     */
    static double surfaceRange(PlanetBinding binding, BodyFrame body, WorldPoint position, double inscribed) {
        WorldVector local = PlanetTransforms.bodyPoint(binding, body, position);
        double chebyshev = Math.max(Math.abs(local.x()), Math.max(Math.abs(local.y()), Math.abs(local.z())));
        double range = position.distanceTo(body.centre());
        if (!(chebyshev > 1e-9) || !(range > 1e-9)) { return inscribed; }
        double surface = binding.radiusMetres() + PlanetApproach.captureHeight(binding);
        return Math.max(inscribed, Math.min(inscribed * Math.sqrt(3), range * surface / chebyshev));
    }

    /** Her distance to the capture boundary in space metres: Chebyshev height above capture, at space scale. */
    public static double boundaryDistance(PlanetBinding binding, BodyFrame body, WorldPoint position) {
        double height = PlanetApproach.faceHeight(binding, PlanetTransforms.bodyPoint(binding, body, position));
        return Math.max(0, (height - PlanetApproach.captureHeight(binding)) * PlanetTransforms.spaceScale(binding));
    }

    /**
     * The first tick within {@code horizon} at which a hull at {@code position} moving at {@code velocity} lies inside
     * the capture height of the rotating cube, evaluated on the cube itself; zero when she already does.
     *
     * @return ticks from {@code now}, empty when she does not cross within the horizon on this course
     */
    public static OptionalLong ticksToCapture(PlanetBinding binding, Track track, WorldPoint position,
            WorldVector velocity, long now, long horizon) {
        Objects.requireNonNull(binding, "binding");
        Objects.requireNonNull(track, "track");
        double inscribed = captureRadius(binding);
        double circumscribed = inscribed * Math.sqrt(3);
        double rate = Math.max(1e-3, track.speedBound() + velocity.length());
        long t = 0;
        for (int evaluations = 0; evaluations < MAX_EVALUATIONS && t <= horizon; evaluations++) {
            Optional<BodyFrame> frame = track.at(now + t);
            if (frame.isEmpty()) { return OptionalLong.empty(); }
            WorldPoint at = position.plus(velocity.scaled(t / TICKS_PER_SECOND));
            double range = at.distanceTo(frame.orElseThrow().centre());
            double boundary = range <= inscribed ? 0 : boundaryDistance(binding, frame.orElseThrow(), at);
            if (boundary <= 0) {
                return OptionalLong.of(t);
            }
            // Outside the circumscribed sphere the range is the bound; inside it the boundary distance is. The
            // Chebyshev norm is 1-Lipschitz, so her body-local point closes on the face no faster than the body moves
            // relative to her plus the spin carries a point at her range: stepping by that cannot step over a crossing
            // (a whole passage beside the body, ten minutes inside the sphere, no longer exhausts the budget).
            double spin = frame.orElseThrow().angularVelocity().length() * range;
            long step = range > circumscribed
                    ? Math.max(1, (long) Math.floor(TICKS_PER_SECOND * (range - circumscribed) / rate))
                    : Math.max(1, (long) Math.floor(TICKS_PER_SECOND * boundary / (rate + spin)));
            t += step;
        }
        return OptionalLong.empty();
    }
}
