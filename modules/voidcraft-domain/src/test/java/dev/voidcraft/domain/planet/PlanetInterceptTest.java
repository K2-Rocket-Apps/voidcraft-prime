package dev.voidcraft.domain.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.PlanetProfiles;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * ADR-0181: the interception solver against Earth, Luna and Mars on their default-pack orbits (compressed 1:100,000,
 * circular, uninclined, spinning), so the speeds are the real game's: Earth about 783 m/s round the Sun, Mars about
 * 636 m/s, and Luna about 923 m/s round Earth on top of Earth's own.
 */
class PlanetInterceptTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final PlanetIntercept.Band BAND = new PlanetIntercept.Band(-320, 575);
    private static final double TICKS = 20;
    /** A hull's achievable acceleration along her bow, m/s^2 (the Endeavour's order of magnitude). */
    private static final double ACCELERATION = 2.0;

    /** A body on a circular orbit round a parent track, spinning about +Y. */
    record Orbit(CelestialKey key, Optional<Orbit> parent, double radius, long period, long phase, long spinPeriod,
            WorldPoint anchor) implements PlanetIntercept.Track {
        WorldPoint centre(long tick) {
            WorldPoint base = parent.map(p -> p.centre(tick)).orElse(anchor);
            double angle = 2 * Math.PI * Math.floorMod(tick + phase, period) / period;
            return base.plus(new WorldVector(radius * Math.cos(angle), 0, radius * Math.sin(angle)));
        }

        WorldVector velocity(long tick) {
            WorldVector base = parent.map(p -> p.velocity(tick)).orElse(WorldVector.ZERO);
            double angle = 2 * Math.PI * Math.floorMod(tick + phase, period) / period;
            double speed = radius * 2 * Math.PI * TICKS / period;
            return base.plus(new WorldVector(-speed * Math.sin(angle), 0, speed * Math.cos(angle)));
        }

        @Override
        public Optional<BodyFrame> at(long tick) {
            double spin = 2 * Math.PI * Math.floorMod(tick, spinPeriod) / spinPeriod;
            return Optional.of(new BodyFrame(key, SPACE, tick, centre(tick), Rotation.ofAxisAngle(0, 1, 0, spin),
                    velocity(tick), new WorldVector(0, 2 * Math.PI * TICKS / spinPeriod, 0)));
        }

        @Override
        public double speedBound() {
            return radius * 2 * Math.PI * TICKS / period + parent.map(Orbit::speedBound).orElse(0.0);
        }
    }

    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final Orbit EARTH_ORBIT = new Orbit(EARTH, Optional.empty(), 149_597_870_700.0 / 100_000,
            240_000, 0, 24_000, WorldPoint.ORIGIN);
    private static final Orbit LUNA_ORBIT = new Orbit(PlanetProfiles.LUNA.body(), Optional.of(EARTH_ORBIT),
            26_440_000_000.0 / 100_000, 36_000, 9_000, 36_000, WorldPoint.ORIGIN);
    private static final Orbit MARS_ORBIT = new Orbit(PlanetProfiles.MARS.body(), Optional.empty(),
            227_939_200_000.0 / 100_000, 450_000, 200_000, 24_600, WorldPoint.ORIGIN);

    private static PlanetBinding binding(PlanetProfile profile) {
        return new PlanetBinding(profile.body(), 1, profile.surface(), profile.radiusBlocks(), 0, 0, 0);
    }

    static Stream<Arguments> bodies() {
        return Stream.of(
                Arguments.of("Earth", new PlanetBinding(EARTH, 1, OVERWORLD, 145_000, 5_800, 0, 0), EARTH_ORBIT),
                Arguments.of("Luna", binding(PlanetProfiles.LUNA), LUNA_ORBIT),
                Arguments.of("Mars", binding(PlanetProfiles.MARS), MARS_ORBIT));
    }

    /**
     * A point on the body's own predicted track (where its centre will be) about {@code ahead} metres of travel in
     * front of it at {@code tick}, or behind it when negative, at height 100. Luna's track curves hard round Earth, so
     * a point on the tangent is not on her path.
     */
    private static WorldPoint onTrackAhead(Orbit orbit, long tick, double ahead) {
        long travel = Math.round(ahead / orbit.velocity(tick).length() * TICKS);
        WorldPoint at = orbit.centre(tick + travel);
        return new WorldPoint(at.x(), 100, at.z());
    }

    private static PlanetIntercept.Capability capability(double acceleration) {
        return new PlanetIntercept.Capability(acceleration, PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bodies")
    void aHullAheadOnTheTrackIsGivenAnInterceptionInsideTheCaptureVolume(String name, PlanetBinding binding,
            Orbit orbit) {
        long now = 1_000;
        double ahead = PlanetIntercept.captureRadius(binding) + 40_000;
        WorldPoint at = onTrackAhead(orbit, now, ahead);
        PlanetIntercept.Plan plan = PlanetIntercept.solve(binding, orbit, at, WorldVector.ZERO,
                capability(ACCELERATION), BAND, now);
        assertEquals(PlanetIntercept.Verdict.INTERCEPTING, plan.verdict(), name);
        assertTrue(plan.feasible());
        WorldPoint aim = plan.aim().orElseThrow();
        // The aim point is inside the body's capture volume at the planned tick, and inside the dimension's band.
        assertEquals(0, PlanetIntercept.boundaryDistance(binding, orbit.at(plan.interceptTick()).orElseThrow(), aim),
                1e-6, name + ": the aim lies inside the capture volume when the body gets there");
        assertTrue(aim.y() >= BAND.minY() && aim.y() <= BAND.maxY());
        // And she can reach it in the time the plan gives her with the acceleration it counts on.
        double seconds = plan.etaSeconds().orElseThrow();
        assertTrue(aim.distanceTo(at) <= PlanetIntercept.reach(seconds, plan.planningAcceleration(),
                PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND) + 1e-6, name);
        assertEquals(ACCELERATION * PlanetIntercept.PLANNING_SHARE, plan.planningAcceleration(), 1e-12);
        assertTrue(plan.relativeSpeed() > 500, name + " moves hundreds of metres a second relative to her");
    }

    /**
     * The 2026-12-23 live run's geometry: at rest a few kilometres beside the body's track, square to its motion, where
     * its centre will be in 220 s. The body passes her by; she has only to cross those kilometres before it does.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("bodies")
    void aHullAtRestBesideTheTrackIsGivenAnInterception(String name, PlanetBinding binding, Orbit orbit) {
        long now = 1_000;
        long passing = now + 220 * 20;
        WorldPoint centre = orbit.centre(passing);
        WorldVector v = orbit.velocity(passing);
        double across = Math.hypot(v.x(), v.z());
        WorldVector side = new WorldVector(-v.z() / across, 0, v.x() / across);
        double outside = Math.min(3_000, PlanetIntercept.captureRadius(binding));
        double offset = PlanetIntercept.captureRadius(binding) + outside;
        WorldPoint at = new WorldPoint(centre.x() + side.x() * offset, 128.5, centre.z() + side.z() * offset);
        PlanetIntercept.Plan plan = PlanetIntercept.solve(binding, orbit, at, WorldVector.ZERO,
                capability(3.97), BAND, now);
        assertEquals(PlanetIntercept.Verdict.INTERCEPTING, plan.verdict(), name + ": " + plan);
        double seconds = plan.etaSeconds().orElseThrow();
        assertTrue(seconds <= 220, name + ": by the time the body is abreast of her, not after: " + seconds + " s");
        assertTrue(plan.aim().orElseThrow().distanceTo(at) <= PlanetIntercept.reach(seconds,
                plan.planningAcceleration(), PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND) + 1e-6, name);
    }

    /**
     * Beyond the band the passing cube sweeps, a hull at rest is not taken; a few kilometres further out than that, the
     * plan aims at the cube's own surface along her ray (not its inscribed sphere, up to 41% further in sideways), so
     * she has those few kilometres and the margin to fly, and the spin cannot make the scan step over the window.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("bodies")
    void beyondTheSweptBandSheIsAskedToFlyOnlyTheGap(String name, PlanetBinding binding, Orbit orbit) {
        long now = 1_000;
        long passing = now + 220 * 20;
        WorldPoint centre = orbit.centre(passing);
        WorldVector v = orbit.velocity(passing);
        double across = Math.hypot(v.x(), v.z());
        WorldVector side = new WorldVector(-v.z() / across, 0, v.x() / across);
        double radius = PlanetIntercept.captureRadius(binding);
        long horizon = 220 * 20 + 2 * Math.round(radius / across * 20);
        double edge = radius;
        while (PlanetIntercept.ticksToCapture(binding, orbit, beside(centre, side, edge), WorldVector.ZERO, now,
                horizon).isPresent()) {
            edge += 250;
        }
        assertTrue(edge > radius * 1.1, name + ": the spinning cube sweeps well beyond its inscribed sphere: " + edge);
        double outside = Math.min(3_000, radius);
        WorldPoint at = beside(centre, side, edge + outside);
        PlanetIntercept.Plan plan = PlanetIntercept.solve(binding, orbit, at, WorldVector.ZERO, capability(3.97),
                BAND, now);
        assertEquals(PlanetIntercept.Verdict.INTERCEPTING, plan.verdict(), name + ": " + plan);
        double flown = plan.aim().orElseThrow().distanceTo(at);
        assertTrue(flown <= PlanetIntercept.reach(plan.etaSeconds().orElseThrow(), plan.planningAcceleration(),
                PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND) + 1e-6, name + ": within her reach");
        if (!name.equals("Luna")) {
            // Luna's track curves round Earth so hard that its earliest reachable window lies elsewhere on it.
            assertTrue(flown < edge + outside - radius, name + ": less than the sphere would ask: " + flown + " m");
        }
    }

    /**
     * A hull at rest just inside the band a passing cube sweeps spends minutes inside its circumscribed sphere before a
     * corner reaches her. The crossing is found on the tick a tick-by-tick scan finds it (one-tick steps inside
     * that sphere ran out of budget after 205 s and answered "never": seen live as a fixture that said she was clear).
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("bodies")
    void aCrossingMinutesInsideTheCircumscribedSphereIsFound(String name, PlanetBinding binding, Orbit orbit) {
        long now = 1_000;
        long passing = now + 300 * 20;
        WorldPoint centre = orbit.centre(passing);
        WorldVector v = orbit.velocity(passing);
        double across = Math.hypot(v.x(), v.z());
        WorldVector side = new WorldVector(-v.z() / across, 0, v.x() / across);
        double radius = PlanetIntercept.captureRadius(binding);
        WorldPoint at = beside(centre, side, radius * 1.3);
        long horizon = 600 * 20;
        long brute = -1;
        for (long t = 0; t <= horizon; t++) {
            if (PlanetIntercept.boundaryDistance(binding, orbit.at(now + t).orElseThrow(), at) <= 0) {
                brute = t;
                break;
            }
        }
        var found = PlanetIntercept.ticksToCapture(binding, orbit, at, WorldVector.ZERO, now, horizon);
        if (brute < 0) {
            assertTrue(found.isEmpty(), name + ": no crossing, none found");
        } else {
            assertEquals(brute, found.orElseThrow(), name + ": the crossing a tick-by-tick scan finds");
        }
    }

    private static WorldPoint beside(WorldPoint centre, WorldVector side, double offset) {
        return new WorldPoint(centre.x() + side.x() * offset, 128.5, centre.z() + side.z() * offset);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bodies")
    void noThrustAndAFarStartBehindTheBodyAreRefusedByName(String name, PlanetBinding binding, Orbit orbit) {
        long now = 0;
        WorldPoint ahead = onTrackAhead(orbit, now, PlanetIntercept.captureRadius(binding) + 40_000);
        assertEquals(PlanetIntercept.Verdict.NO_THRUST, PlanetIntercept.solve(binding, orbit, ahead,
                WorldVector.ZERO, capability(0), BAND, now).verdict(), name + ": no thrust, no interception");
        assertEquals(PlanetIntercept.Verdict.NO_THRUST, PlanetIntercept.solve(binding, orbit, ahead,
                WorldVector.ZERO, capability(PlanetIntercept.MIN_ACCELERATION), BAND, now).verdict(),
                name + ": a hull that can barely move counts as none");
        // Behind the body and far off its track: a 100 m/s hull cannot catch a body moving several hundred.
        WorldPoint behind = onTrackAhead(orbit, now, -(PlanetIntercept.captureRadius(binding) + 400_000));
        PlanetIntercept.Plan chase = PlanetIntercept.solve(binding, orbit, behind, WorldVector.ZERO,
                capability(ACCELERATION), BAND, now);
        assertEquals(PlanetIntercept.Verdict.UNREACHABLE, chase.verdict(), name);
        assertTrue(chase.etaSeconds().isEmpty());
        assertFalse(chase.feasible());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bodies")
    void theCrossingIsFoundOnTheExactTickWithoutSteppingOverIt(String name, PlanetBinding binding, Orbit orbit) {
        long now = 5_000;
        // A hull at rest just off the body's track, and one drifting across it: the first tick her own motion puts
        // her inside the rotating cube's capture height is found exactly, compared with a tick-by-tick search.
        for (WorldVector drift : new WorldVector[] {WorldVector.ZERO, new WorldVector(3, 0, -7)}) {
            WorldPoint at = onTrackAhead(orbit, now, PlanetIntercept.captureRadius(binding) * 1.9 + 3_000);
            OptionalLong fast = PlanetIntercept.ticksToCapture(binding, orbit, at, drift, now, 40_000);
            long brute = -1;
            for (long t = 0; t <= 40_000; t++) {
                WorldPoint p = at.plus(drift.scaled(t / TICKS));
                if (PlanetIntercept.boundaryDistance(binding, orbit.at(now + t).orElseThrow(), p) <= 0) {
                    brute = t;
                    break;
                }
            }
            assertTrue(brute > 0, name + ": the body sweeps over her");
            assertEquals(brute, fast.orElseThrow(), name + " drift " + drift);
        }
        // Already inside: zero. Far off the track: none within the horizon.
        WorldPoint inside = orbit.centre(now).plus(new WorldVector(0, 10, 0));
        assertEquals(0, PlanetIntercept.ticksToCapture(binding, orbit, inside, WorldVector.ZERO, now, 100)
                .orElseThrow());
        WorldPoint far = orbit.centre(now).plus(new WorldVector(0, 0, 0)).plus(
                orbit.velocity(now).scaled(-1_000 / orbit.velocity(now).length()))
                .plus(new WorldVector(0, 0, 0));
        WorldPoint off = new WorldPoint(far.x() + 9_000_000, 100, far.z() + 9_000_000);
        assertTrue(PlanetIntercept.ticksToCapture(binding, orbit, off, WorldVector.ZERO, now, 1_000).isEmpty());
    }

    /**
     * The closed loop the runtime runs, as point masses: a hull with a bounded acceleration and the interception's
     * cruise flies to the aim point, re-solved every ten ticks as the body moves, and the body's capture volume
     * reaches her within the horizon. Nothing moves her but her own (bounded) acceleration.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("bodies")
    void flyingThePlanAsAPointMassCarriesHerOverTheCaptureLine(String name, PlanetBinding binding, Orbit orbit) {
        long now = 2_000;
        // Off the track to one side as well as ahead, so she must cross the body's path to meet it.
        long travel = Math.round((PlanetIntercept.captureRadius(binding) + 60_000) / orbit.velocity(now).length()
                * TICKS);
        WorldVector side = orbit.velocity(now + travel).cross(new WorldVector(0, 1, 0));
        side = side.scaled(1 / side.length());
        WorldPoint p = onTrackAhead(orbit, now, PlanetIntercept.captureRadius(binding) + 60_000)
                .plus(side.scaled(PlanetIntercept.captureRadius(binding) * 0.8));
        WorldVector v = WorldVector.ZERO;
        double maxAcceleration = 0;
        PlanetIntercept.Plan plan = null;
        long crossed = -1;
        for (long t = 0; t <= PlanetIntercept.HORIZON_TICKS; t++) {
            long tick = now + t;
            if (PlanetIntercept.boundaryDistance(binding, orbit.at(tick).orElseThrow(), p) <= 0) {
                crossed = t;
                break;
            }
            if (t % 10 == 0) {
                plan = PlanetIntercept.solve(binding, orbit, p, v, capability(ACCELERATION), BAND, tick);
                assertTrue(plan.feasible(), name + " at tick " + t + ": " + plan.verdict());
            }
            WorldVector wanted = WorldVector.ZERO;
            if (plan.aim().isPresent()) {
                WorldVector to = plan.aim().orElseThrow().minus(p);
                double distance = to.length();
                double speed = Math.min(PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND,
                        Math.sqrt(2 * plan.planningAcceleration() * distance));
                wanted = distance < 1e-6 ? WorldVector.ZERO : to.scaled(speed / distance);
            }
            WorldVector dv = wanted.minus(v);
            double limit = ACCELERATION / TICKS;
            if (dv.length() > limit) { dv = dv.scaled(limit / dv.length()); }
            maxAcceleration = Math.max(maxAcceleration, dv.length() * TICKS);
            v = v.plus(dv);
            p = p.plus(v.scaled(1 / TICKS));
        }
        assertTrue(crossed > 0, name + " crossed the capture line");
        assertTrue(maxAcceleration <= ACCELERATION + 1e-9, "never more than her thrusters give");
        assertTrue(v.length() <= PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND + 1e-6);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bodies")
    void solvingCostsABoundedNumberOfFrameEvaluations(String name, PlanetBinding binding, Orbit orbit) {
        int[] evaluations = {0};
        PlanetIntercept.Track counted = new PlanetIntercept.Track() {
            @Override public Optional<BodyFrame> at(long tick) {
                evaluations[0]++;
                return orbit.at(tick);
            }

            @Override public double speedBound() { return orbit.speedBound(); }
        };
        WorldPoint behind = onTrackAhead(orbit, 0, -(PlanetIntercept.captureRadius(binding) + 400_000));
        PlanetIntercept.solve(binding, counted, behind, WorldVector.ZERO, capability(ACCELERATION), BAND, 0);
        assertTrue(evaluations[0] <= PlanetIntercept.MAX_EVALUATIONS + 1, name + ": " + evaluations[0]);
        evaluations[0] = 0;
        WorldPoint ahead = onTrackAhead(orbit, 0, PlanetIntercept.captureRadius(binding) + 40_000);
        PlanetIntercept.solve(binding, counted, ahead, WorldVector.ZERO, capability(ACCELERATION), BAND, 0);
        assertTrue(evaluations[0] < 400, name + " solved in " + evaluations[0] + " evaluations");
    }
}
