package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link TractorSpringMath}: the spring, its clamps, its effective mass, and its refusal to return a
 * number that is not one (ADR-0072 D2).
 */
class TractorSpringMathTest {

    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;
    private static final ShipFrame SOURCE = TractorBodies.frame(new WorldPoint(0, 100, 0), Rotation.IDENTITY);
    private static final ShipFrame TARGET = TractorBodies.frame(new WorldPoint(30, 100, 0), Rotation.IDENTITY);
    private static final ModelPoint CELL = new ModelPoint(0.5, 0.5, 0.5);
    private static final ModelVector PLUS_X = new ModelVector(1, 0, 0);

    @Test
    @DisplayName("a target past the rest point is pulled back toward the source, and the source forward")
    void springPullsTowardTheRestPoint() {
        TractorSpringMath.Result result = solveStill(20.0, 1e9);
        // Beam 30 m, commanded 20 m: e = +10 m along +X, so the target is pulled toward −X.
        assertEquals(10.0, result.error().x(), 1e-9);
        assertTrue(result.force().x() < 0.0, "target must be pulled back: " + result.force());
        assertTrue(result.onSource().forceNewtons().x() > 0.0, "source must be pulled forward");
    }

    @Test
    @DisplayName("the two ships' net force is zero: linear momentum is conserved exactly")
    void netForceIsZero() {
        TractorSpringMath.Body source = TractorBodies.body(SOURCE, 7000.0, new ModelPoint(2, 1, 3),
                TractorBodies.diagonal(4e4), new WorldVector(1, 0, 0.5), new WorldVector(0, 0.1, 0));
        TractorSpringMath.Body target = TractorBodies.body(TARGET, 2000.0, new ModelPoint(-1, 0.5, 2),
                TractorBodies.diagonal(9e3), new WorldVector(-2, 0.3, 0), new WorldVector(0.02, 0, -0.1));
        TractorSpringMath.Result result = TractorSpringMath.solve(source, target,
                new TractorSpringMath.Link(CELL, PLUS_X, 22.0, CELL), 1e9, BEHAVIOUR);
        WorldVector sum = SOURCE.toWorld(result.onSource().forceNewtons())
                .plus(TARGET.toWorld(result.onTarget().forceNewtons()));
        assertEquals(0.0, sum.length(), 1e-9);
    }

    @Test
    @DisplayName("each ship's torque is its own lever crossed with its own force, plus the damping couple")
    void torqueIsLeverCrossForce() {
        ModelPoint targetCentre = new ModelPoint(2.5, -1.0, 0.5);
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 5000.0, CELL, TractorBodies.diagonal(1e4));
        TractorSpringMath.Body target = TractorBodies.still(TARGET, 5000.0, targetCentre, TractorBodies.diagonal(1e4));
        TractorSpringMath.Result result = TractorSpringMath.solve(source, target,
                new TractorSpringMath.Link(CELL, PLUS_X, 25.0, CELL), 1e9, BEHAVIOUR);
        ModelVector lever = CELL.minus(targetCentre);
        ModelVector expected = lever.cross(result.onTarget().forceNewtons());
        ModelVector actual = result.onTarget().torqueNewtonMetres();
        assertEquals(expected.x(), actual.x(), 1e-6);
        assertEquals(expected.y(), actual.y(), 1e-6);
        assertEquals(expected.z(), actual.z(), 1e-6);
        assertTrue(expected.length() > 0.0, "an off-centre latch must turn the target");
    }

    @Test
    @DisplayName("the force is clamped to the cap, keeping its direction")
    void forceIsClampedToTheCap() {
        TractorSpringMath.Result free = solveStill(5.0, 1e12);
        TractorSpringMath.Result capped = solveStill(5.0, 1000.0);
        assertTrue(free.force().length() > 1000.0);
        assertEquals(1000.0, capped.force().length(), 1e-6);
        assertEquals(free.force().x() / free.force().length(), capped.force().x() / capped.force().length(), 1e-9);
        assertEquals(free.unclampedForce().length(), capped.unclampedForce().length(), 1e-6);
        assertTrue(capped.overload(1000.0) > 0.0);
        assertEquals(0.0, free.overload(1e12), 0.0);
    }

    @Test
    @DisplayName("the acceleration cap limits the beam to a_max times the lighter ship's mass")
    void accelerationCapBindsOnLightShips() {
        TractorSpringMath.Body light = TractorBodies.still(SOURCE, 50.0, CELL, TractorBodies.diagonal(10));
        TractorSpringMath.Body heavy = TractorBodies.still(TARGET, 1e6, CELL, TractorBodies.diagonal(1e8));
        TractorSpringMath.Result result = TractorSpringMath.solve(light, heavy,
                new TractorSpringMath.Link(CELL, PLUS_X, 5.0, CELL), 1e12, BEHAVIOUR);
        assertEquals(BEHAVIOUR.maxAccelerationMetresPerSecondSquared() * 50.0, result.force().length(), 1e-6);
    }

    @Test
    @DisplayName("an off-centre attachment is lighter than the hull: the effective mass drops")
    void effectiveMassDropsOffCentre() {
        InertiaTensor inertia = TractorBodies.diagonal(1e5);
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, inertia);
        TractorSpringMath.Body centred = TractorBodies.still(TARGET, 1e4, CELL, inertia);
        TractorSpringMath.Body offCentre = TractorBodies.still(TARGET, 1e4, new ModelPoint(0.5, 0.5, 10.5), inertia);
        double atCentre = TractorSpringMath.effectiveMass(source, CELL, centred, CELL);
        double away = TractorSpringMath.effectiveMass(source, CELL, offCentre, CELL);
        assertEquals(5000.0, atCentre, 1e-6, "two centred 10 t hulls reduce to 5 t");
        assertTrue(away < atCentre, "a latch 10 m off the centre of mass must be lighter: " + away);
    }

    @Test
    @DisplayName("the damping term opposes the relative velocity")
    void dampingOpposesRelativeVelocity() {
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body receding = TractorBodies.body(TARGET, 1e4, CELL, TractorBodies.diagonal(1e5),
                new WorldVector(3, 0, 0), WorldVector.ZERO);
        // At the rest point, so the spring term is zero and only damping acts.
        TractorSpringMath.Result result = TractorSpringMath.solve(source, receding,
                new TractorSpringMath.Link(CELL, PLUS_X, 30.0, CELL), 1e12, BEHAVIOUR);
        assertEquals(0.0, result.error().length(), 1e-9);
        assertTrue(result.force().x() < 0.0, "a receding target must be braked: " + result.force());
        double mu = result.effectiveMass();
        assertEquals(-2.0 * BEHAVIOUR.dampingRatio() * mu * BEHAVIOUR.omega() * 3.0, result.force().x(), 1e-6);
    }

    @Test
    @DisplayName("relative spin is damped by an equal and opposite couple, capped by the torque arm")
    void relativeSpinIsDamped() {
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body spinning = TractorBodies.body(TARGET, 1e4, CELL, TractorBodies.diagonal(1e5),
                WorldVector.ZERO, new WorldVector(0, 0.2, 0));
        TractorSpringMath.Result result = TractorSpringMath.solve(source, spinning,
                new TractorSpringMath.Link(CELL, PLUS_X, 30.0, CELL), 1e12, BEHAVIOUR);
        assertTrue(result.torque().y() < 0.0, "the target's spin must be opposed: " + result.torque());
        // I_eff about y for two equal 1e5 tensors is 5e4; c_rot = 1/s × 5e4; τ = −c_rot × 0.2.
        assertEquals(-0.2 * 5e4, result.torque().y(), 1e-6);
        TractorSpringMath.Result capped = TractorSpringMath.solve(source, spinning,
                new TractorSpringMath.Link(CELL, PLUS_X, 30.0, CELL), 100.0, BEHAVIOUR);
        assertEquals(100.0 * BEHAVIOUR.torqueArmMetres(), capped.torque().length(), 1e-6);
    }

    @Test
    @DisplayName("nothing moving and nothing displaced gives exactly zero, never NaN")
    void atRestIsZero() {
        TractorSpringMath.Result result = solveStill(30.0, 1e9);
        assertTrue(result.finite());
        assertEquals(0.0, result.force().length(), 0.0);
        assertEquals(0.0, result.torque().length(), 0.0);
    }

    @Test
    @DisplayName("a singular inertia tensor is reported as not finite rather than published")
    void singularInertiaIsNotFinite() {
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body flat = TractorBodies.still(TARGET, 1e4, CELL,
                new InertiaTensor(1, 0, 0, 0, 1, 0, 0, 0, 0));
        TractorSpringMath.Result result = TractorSpringMath.solve(source, flat,
                new TractorSpringMath.Link(CELL, PLUS_X, 20.0, CELL), 1e9, BEHAVIOUR);
        assertFalse(result.finite());
        assertEquals(0.0, result.force().length(), 0.0);
    }

    @Test
    @DisplayName("a velocity so large the damping term overflows is reported as not finite, never thrown")
    void anOverflowingVelocityIsNotFiniteRatherThanAnException() {
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body racing = TractorBodies.body(TARGET, 1e4, CELL, TractorBodies.diagonal(1e5),
                new WorldVector(1.0e308, 0, 0), WorldVector.ZERO);
        TractorSpringMath.Result result = TractorSpringMath.solve(source, racing,
                new TractorSpringMath.Link(CELL, PLUS_X, 20.0, CELL), 1e9, BEHAVIOUR);
        assertFalse(result.finite(), "the link must be dropped as NUMERIC_FAULT, not crash the tick");
        assertEquals(0.0, result.force().length(), 0.0);
        assertEquals(Wrench.ZERO, result.onTarget());
        assertEquals(Wrench.ZERO, result.onSource());
    }

    @Test
    @DisplayName("the force cap multiplies strength, power, health, range and ramp")
    void forceCapMultipliesEveryDerating() {
        TractorTuning tuning = TractorTuning.STANDARD;
        assertEquals(tuning.maxForceNewtons(), TractorSpringMath.forceCap(tuning, 1000, 1.0, 1.0, 10.0, 20), 1e-6);
        assertEquals(tuning.maxForceNewtons() * 0.5 * 0.5 * 0.5,
                TractorSpringMath.forceCap(tuning, 500, 0.5, 0.5, 10.0, 20), 1e-6);
        assertEquals(0.0, TractorSpringMath.forceCap(tuning, 1000, 0.0, 1.0, 10.0, 20), 0.0,
                "an emitter served nothing goes limp at once");
        assertEquals(tuning.maxForceNewtons() / 20.0, TractorSpringMath.forceCap(tuning, 1000, 1.0, 1.0, 10.0, 1),
                1e-6, "the force ramps in over the latch ramp");
    }

    @Test
    @DisplayName("range falloff is full to R/2, linear to 40% at R, and held there to the break range")
    void rangeFalloff() {
        TractorTuning tuning = TractorTuning.STANDARD;
        assertEquals(1.0, TractorSpringMath.rangeFalloff(0.0, tuning), 0.0);
        assertEquals(1.0, TractorSpringMath.rangeFalloff(48.0, tuning), 0.0);
        assertEquals(0.7, TractorSpringMath.rangeFalloff(72.0, tuning), 1e-9);
        assertEquals(0.4, TractorSpringMath.rangeFalloff(96.0, tuning), 1e-9);
        assertEquals(0.4, TractorSpringMath.rangeFalloff(105.0, tuning), 1e-9);
        assertEquals(105.6, tuning.breakRangeMetres(), 1e-9);
        assertEquals(86.4, tuning.pushReleaseMetres(), 1e-9);
    }

    @Test
    @DisplayName("strain grows by the overload while overloaded and bleeds off at 0.05 a tick otherwise")
    void strainStep() {
        assertEquals(1.5, TractorSpringMath.strainStep(1.0, 0.5, BEHAVIOUR), 1e-12);
        assertEquals(0.95, TractorSpringMath.strainStep(1.0, 0.0, BEHAVIOUR), 1e-12);
        assertEquals(0.0, TractorSpringMath.strainStep(0.01, 0.0, BEHAVIOUR), 0.0);
    }

    @Test
    @DisplayName("the load integral takes up the axial error outside its deadband, and leaks away within it")
    void loadIntegralStepsOutsideTheDeadbandAndLeaksWithin() {
        double dt = TractorBehaviour.TICK_SECONDS;
        // 10 m beyond the rest point: 10 m for one 0.05 s tick, on top of what was taken up.
        assertEquals(10.0 * dt, TractorSpringMath.loadIntegralStep(0.0, 10.0, BEHAVIOUR), 1e-12);
        assertEquals(1.0 + 0.3 * dt, TractorSpringMath.loadIntegralStep(1.0, 0.3, BEHAVIOUR), 1e-12);
        // Short of it with a load still pushing it out: that load is dropped, never carried past the rest point.
        assertEquals(-2.0 * dt, TractorSpringMath.loadIntegralStep(1.0, -2.0, BEHAVIOUR), 1e-12);
        // In place: it lets go at the leak rate, whatever its sign, and never reverses.
        assertEquals(4.0 * Math.exp(-BEHAVIOUR.loadLeakPerSecond() * dt),
                TractorSpringMath.loadIntegralStep(4.0, 0.1, BEHAVIOUR), 1e-12);
        assertEquals(-4.0 * Math.exp(-BEHAVIOUR.loadLeakPerSecond() * dt),
                TractorSpringMath.loadIntegralStep(-4.0, -0.2, BEHAVIOUR), 1e-12);
    }

    @Test
    @DisplayName("the load is the spring's carried impulse less the momentum it bought: ȧ/(rω²) along the beam")
    void momentumOverStiffness() {
        // 2 m/s along a beam whose pair is a quarter as mobile as the worst axis: μ_ax = 4μ, so the momentum
        // over k = μω² is 4μ·2/(μ·1) = 8 m·s.
        assertEquals(8.0, TractorSpringMath.momentumOverStiffness(2.0, 0.25, BEHAVIOUR), 1e-12);
        assertEquals(-2.0, TractorSpringMath.momentumOverStiffness(-2.0, 1.0, BEHAVIOUR), 1e-12);
        assertEquals(0.0, TractorSpringMath.momentumOverStiffness(2.0, 0.0, BEHAVIOUR), 0.0);
        assertEquals(0.0, TractorSpringMath.momentumOverStiffness(Double.NaN, 1.0, BEHAVIOUR), 0.0);
    }

    @Test
    @DisplayName("the observer's gain is capped by the lesser hull's share of the motion, so the ground may hold"
            + " either; a hull too heavy to swing on is left out")
    void theObserverRatioIsCappedByTheLesserShare() {
        WorldVector along = new WorldVector(1, 0, 0);
        TractorSpringMath.Body even = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e6));
        TractorSpringMath.Body twin = TractorBodies.still(TARGET, 1e4, CELL, TractorBodies.diagonal(1e6));
        double mu = TractorSpringMath.effectiveMass(even, CELL, twin, CELL);
        assertEquals(1.0, TractorSpringMath.mobilityRatio(even, CELL, twin, CELL, along, mu), 1e-9);
        assertEquals(1.0, TractorSpringMath.observerRatio(even, CELL, twin, CELL, along, mu, BEHAVIOUR), 1e-9,
                "two equal hulls: each holds half, and ζω³/κ = 2.5 times a half is more than the whole");
        // A 1,000 t carrier on a 20 t craft: the carrier's share is about 2 %, and it is what moves while the
        // ground holds the craft.
        TractorSpringMath.Body carrier = TractorBodies.still(SOURCE, 1e6, CELL, TractorBodies.diagonal(1e9));
        TractorSpringMath.Body craft = TractorBodies.still(TARGET, 2e4, CELL, TractorBodies.diagonal(1e6));
        double pair = TractorSpringMath.effectiveMass(carrier, CELL, craft, CELL);
        double share = pair / 1e6;
        assertEquals(2.5 * share,
                TractorSpringMath.observerRatio(carrier, CELL, craft, CELL, along, pair, BEHAVIOUR), 1e-9);
        // A hull ten thousand times heavier than the other is not swung on at all: the observer is whole.
        TractorSpringMath.Body anchor = TractorBodies.still(SOURCE, 1e12, CELL, TractorBodies.diagonal(1e15));
        double held = TractorSpringMath.effectiveMass(anchor, CELL, craft, CELL);
        assertEquals(TractorSpringMath.mobilityRatio(anchor, CELL, craft, CELL, along, held),
                TractorSpringMath.observerRatio(anchor, CELL, craft, CELL, along, held, BEHAVIOUR), 1e-12);
    }

    @Test
    @DisplayName("what is carried integrates the force as applied: a capped pull takes up only what it pulled")
    void theCarriedLoadIntegratesTheAppliedForce() {
        double dt = TractorBehaviour.TICK_SECONDS;
        double k = 1e4;
        double gain = 4e3;
        // Unclamped, the spring applied −k(a + τȧ) − G·z: exactly the step, less the momentum term.
        double shaped = 1.0;
        double load = TractorSpringMath.loadIntegralStep(shaped, 3.0, 0.0, BEHAVIOUR);
        double applied = -k * 3.0 - gain * load;
        assertEquals(load - 0.25, TractorSpringMath.carriedLoad(shaped, load, 0.25, 3.0, applied, gain, k, 1e9,
                BEHAVIOUR), 1e-12);
        // Capped at half of that, only what was applied beyond the load is taken up.
        double capped = applied / 2.0;
        assertEquals(shaped - (capped + gain * load) / k * dt - 0.25,
                TractorSpringMath.carriedLoad(shaped, load, 0.25, 3.0, capped, gain, k, 1e9, BEHAVIOUR), 1e-12);
        // Inside the deadband nothing is integrated: the leaked load is carried as it is.
        assertEquals(0.9, TractorSpringMath.carriedLoad(0.9, 0.9, 0.0, 0.1, -5e4, gain, k, 1e9, BEHAVIOUR), 0.0);
        // And never past the anti-windup limit.
        assertEquals(2.0 - 0.25, TractorSpringMath.carriedLoad(5.0, 5.0, 0.25, 3.0, -1e9, gain, k, 2.0, BEHAVIOUR),
                1e-12);
    }

    @Test
    @DisplayName("a fresh link holds no load whatever the pair's momentum: a latch on a moving hull is not a load")
    void aFreshLinkHoldsNoLoad() {
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body receding = TractorBodies.body(TARGET, 1e4, CELL, TractorBodies.diagonal(1e5),
                new WorldVector(6, 0, 0), WorldVector.ZERO);
        TractorSpringMath.Link link = new TractorSpringMath.Link(CELL, PLUS_X, 20.0, CELL);
        TractorSpringMath.Result fresh = TractorSpringMath.solve(source, receding, link,
                TractorSpringMath.FRESH_LOAD, 1e9, BEHAVIOUR);
        double mu = fresh.effectiveMass();
        double lead = 2.0 * BEHAVIOUR.dampingRatio() / BEHAVIOUR.omega();
        double step = (10.0 + lead * 6.0) * TractorBehaviour.TICK_SECONDS;
        assertEquals(mu * BEHAVIOUR.loadIntegralPerSecondCubed() * step, fresh.loadForce().length(), 1e-6,
                "one tick of the spring's ask, and nothing for the 6 m/s the target already had");
        TractorSpringMath.Result zero = TractorSpringMath.solve(source, receding, link, 0.0, 1e9, BEHAVIOUR);
        assertTrue(zero.loadForce().length() > 5.0 * fresh.loadForce().length(),
                "a plain zero reads that momentum as a load: " + zero.loadForce() + " against " + fresh.loadForce());
    }

    @Test
    @DisplayName("the load integral takes up the spring's own axial ask, a + τȧ, so a lag the target is already"
            + " closing is not a load")
    void loadIntegralTakesUpTheSpringsAsk() {
        double dt = TractorBehaviour.TICK_SECONDS;
        double lead = 2.0 * BEHAVIOUR.dampingRatio() / BEHAVIOUR.omega();
        // A reel's steady tracking lag: 2 m behind a rest point moving in at 1 m/s, the target following at
        // the same 1 m/s — the spring asks nothing (k·2 − c·1 = 0), and nothing is taken up.
        assertEquals(2.0, lead, 1e-12, "τ = c/k = 2ζ/ω for the shipped spring");
        assertEquals(0.0, TractorSpringMath.loadIntegralStep(0.0, 2.0, -1.0, BEHAVIOUR), 1e-12);
        // Standing still 3 m out, held back by something: the whole error is taken up, as the 3-arg step does.
        assertEquals(3.0 * dt, TractorSpringMath.loadIntegralStep(0.0, 3.0, 0.0, BEHAVIOUR), 1e-12);
        assertEquals(TractorSpringMath.loadIntegralStep(0.5, 3.0, BEHAVIOUR),
                TractorSpringMath.loadIntegralStep(0.5, 3.0, 0.0, BEHAVIOUR), 0.0);
        // Drawing away at 0.5 m/s: the spring asks more than the error alone, and that is taken up.
        assertEquals(1.0 + (3.0 + lead * 0.5) * dt, TractorSpringMath.loadIntegralStep(1.0, 3.0, 0.5, BEHAVIOUR),
                1e-12);
        // Closing faster than the spring would bring it in: the ask has turned, and what was taken up unwinds.
        assertEquals(1.0 + (3.0 - lead * 2.5) * dt, TractorSpringMath.loadIntegralStep(1.0, 3.0, -2.5, BEHAVIOUR),
                1e-12);
        // Inside the deadband the speed changes nothing: it only leaks.
        assertEquals(TractorSpringMath.loadIntegralStep(4.0, 0.1, BEHAVIOUR),
                TractorSpringMath.loadIntegralStep(4.0, 0.1, -3.0, BEHAVIOUR), 0.0);
    }

    @Test
    @DisplayName("the load integral pulls along the beam only, adds to the spring, and is carried in the result")
    void theLoadIntegralPullsAlongTheBeam() {
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body target = TractorBodies.still(TARGET, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Link link = new TractorSpringMath.Link(CELL, PLUS_X, 20.0, CELL);
        TractorSpringMath.Result bare = TractorSpringMath.solve(source, target, link, 1e9, BEHAVIOUR);
        TractorSpringMath.Result loaded = TractorSpringMath.solve(source, target, link, 50.0, 1e9, BEHAVIOUR);

        double z = 50.0 + 10.0 * TractorBehaviour.TICK_SECONDS;
        assertEquals(z, loaded.loadIntegral(), 1e-12);
        double load = loaded.effectiveMass() * BEHAVIOUR.loadIntegralPerSecondCubed() * z;
        assertEquals(-load, loaded.loadForce().x(), 1e-6, "toward the source, along the beam");
        assertEquals(0.0, Math.hypot(loaded.loadForce().y(), loaded.loadForce().z()), 1e-12);
        assertEquals(bare.force().x() - load, loaded.force().x(), 1e-6, "the spring's pull plus the load");
        assertEquals(0.0, bare.loadIntegral(), 0.0, "the bare spring carries nothing");
        assertEquals(WorldVector.ZERO, bare.loadForce());
        // Momentum is still conserved exactly: the source takes the load's reaction.
        WorldVector sum = SOURCE.toWorld(loaded.onSource().forceNewtons())
                .plus(TARGET.toWorld(loaded.onTarget().forceNewtons()));
        assertEquals(0.0, sum.length(), 1e-6);
    }

    @Test
    @DisplayName("the load integral winds up no further than the cap, and strain is still the spring's own ask")
    void theLoadIntegralIsHeldToTheCap() {
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body target = TractorBodies.still(TARGET, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Link link = new TractorSpringMath.Link(CELL, PLUS_X, 20.0, CELL);
        double cap = 20_000.0;
        TractorSpringMath.Result result = TractorSpringMath.solve(source, target, link, 1e9, cap, BEHAVIOUR);
        double gain = result.effectiveMass() * BEHAVIOUR.loadIntegralPerSecondCubed();
        assertEquals(cap / gain, result.loadIntegral(), 1e-9, "anti-windup: |μκz| is at most the cap");
        assertEquals(cap, result.force().length(), 1e-6);
        assertEquals(cap, result.loadForce().length(), 1e-6);
        // The spring alone asks μω²·10 m = 50 kN of this pair: past a 20 kN cap by 1.5, load or no load.
        TractorSpringMath.Result bare = TractorSpringMath.solve(source, target, link, cap, BEHAVIOUR);
        assertEquals(bare.overload(cap), result.overload(cap), 1e-12);
        assertEquals(1.5, result.overload(cap), 1e-9);
    }

    private static TractorSpringMath.Result solveStill(double holdLength, double cap) {
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1e4, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body target = TractorBodies.still(TARGET, 1e4, CELL, TractorBodies.diagonal(1e5));
        return TractorSpringMath.solve(source, target,
                new TractorSpringMath.Link(CELL, PLUS_X, holdLength, CELL), cap, BEHAVIOUR);
    }
}
