package dev.voidcraft.model.collision;

import static dev.voidcraft.model.collision.ContactFixtures.UNIT;
import static dev.voidcraft.model.collision.ContactFixtures.WEST;
import static dev.voidcraft.model.collision.ContactFixtures.free;
import static dev.voidcraft.model.collision.ContactFixtures.refused;
import static dev.voidcraft.model.collision.ContactFixtures.solved;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.ContactSolution.Refusal;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Issue #646: invalid data, absent physics views, singular tensors, zero vectors and large values come back as a typed
 * refusal or a capped answer, never an exception, a NaN or a negative energy.
 */
class ContactMathRefusalTest {

    private static final WorldPoint P = new WorldPoint(0, 64, 0);

    private static ContactInput against(ContactBody a) {
        return ContactInput.of(a, new ContactBody.Fixed(), P, WEST, 0.2, 5);
    }

    private static ContactBody.Free withMass(double mass) {
        return new ContactBody.Free(mass, new WorldPoint(-5, 64, 0), new WorldVector(10, 0, 0), WorldVector.ZERO,
                Rotation.IDENTITY, UNIT, 1);
    }

    private static ContactBody.Free withTensor(InertiaTensor tensor) {
        return free(100, new WorldPoint(-5, 64, 0), new WorldVector(10, 0, 0), WorldVector.ZERO, Rotation.IDENTITY,
                tensor);
    }

    @Test
    void absentViewsAndTwoFixedBodiesAreRefused() {
        assertEquals(Refusal.PHYSICS_VIEW_ABSENT, refused(against(new ContactBody.Absent("no physics view"))));
        assertEquals(Refusal.PHYSICS_VIEW_ABSENT,
                refused(ContactInput.of(withMass(5), new ContactBody.Absent("gone"), P, WEST, 0, 1)));
        assertEquals(Refusal.NO_FREE_BODY,
                refused(ContactInput.of(new ContactBody.Fixed(), new ContactBody.Fixed(), P, WEST, 0, 1)));
    }

    @Test
    void badMassesAreRefusedNotReplacedByAGuess() {
        assertEquals(Refusal.NON_FINITE_INPUT, refused(against(withMass(Double.NaN))));
        assertEquals(Refusal.NON_FINITE_INPUT, refused(against(withMass(Double.POSITIVE_INFINITY))));
        assertEquals(Refusal.NON_POSITIVE_MASS, refused(against(withMass(0))));
        assertEquals(Refusal.NON_POSITIVE_MASS, refused(against(withMass(-1))));
        assertEquals(Refusal.OUT_OF_RANGE, refused(against(withMass(ContactMath.MAX_MASS_KG * 1.01))));
        // So small that 1/m overflows: refused, not carried into the trace as an infinite inverse mass.
        assertEquals(Refusal.OUT_OF_RANGE, refused(against(withMass(Double.MIN_VALUE))));
        assertEquals(Refusal.OUT_OF_RANGE, refused(against(withMass(ContactMath.MIN_MASS_KG / 2))));
        assertTrue(ContactMath.solve(against(withMass(ContactMath.MIN_MASS_KG))) instanceof ContactSolution.Solved);
        assertTrue(ContactMath.solve(against(withMass(ContactMath.MAX_MASS_KG))) instanceof ContactSolution.Solved);
    }

    @Test
    void degenerateNormalsAreRefusedNotNormalised() {
        var a = withMass(5);
        assertEquals(Refusal.DEGENERATE_NORMAL,
                refused(ContactInput.of(a, new ContactBody.Fixed(), P, WorldVector.ZERO, 0, 1)));
        assertEquals(Refusal.DEGENERATE_NORMAL,
                refused(ContactInput.of(a, new ContactBody.Fixed(), P, new WorldVector(-2, 0, 0), 0, 1)));
        assertEquals(Refusal.DEGENERATE_NORMAL,
                refused(ContactInput.of(a, new ContactBody.Fixed(), P, new WorldVector(-1, 1.0e-3, 0), 0, 1)));
        assertEquals(Refusal.DEGENERATE_NORMAL,
                refused(ContactInput.of(a, new ContactBody.Fixed(), P, new WorldVector(1e300, 1e300, 0), 0, 1)));
    }

    @Test
    void singularAsymmetricAndIndefiniteTensorsAreRefused() {
        assertEquals(Refusal.INVALID_INERTIA, refused(against(withTensor(InertiaTensor.rowMajor(0, 0, 0, 0, 0, 0,
                0, 0, 0)))));
        assertEquals(Refusal.INVALID_INERTIA, refused(against(withTensor(ContactFixtures.diagonal(1, 1, 0)))));
        assertEquals(Refusal.INVALID_INERTIA, refused(against(withTensor(ContactFixtures.diagonal(1, 1, -1)))));
        assertEquals(Refusal.INVALID_INERTIA, refused(against(withTensor(ContactFixtures.diagonal(-1, -1, -1)))));
        assertEquals(Refusal.INVALID_INERTIA,
                refused(against(withTensor(InertiaTensor.rowMajor(1, 0.5, 0, 0, 1, 0, 0, 0, 1)))));
        // Symmetric with a positive diagonal but not positive definite: det < 0.
        assertEquals(Refusal.INVALID_INERTIA,
                refused(against(withTensor(InertiaTensor.rowMajor(1, 2, 0, 2, 1, 0, 0, 0, 1)))));
        // Review finding: an asymmetry inside the tolerance made the stored matrix's leading minor positive while its
        // symmetric part (what the quadratic forms read) has eigenvalues (-0.001, -0.001, 1). It gave a negative
        // tangential mass and a negative rotational kinetic energy before the check read the symmetric part.
        InertiaTensor indefinite = InertiaTensor.rowMajor(9.996344030316351e-17, 4.9e-10, 0.03162277660168537,
                -4.9e-10, -0.001, 0, 0.03162277660168537, 0, 0.999);
        var tricked = new ContactBody.Free(1, new WorldPoint(0, 0, 0), new WorldVector(-10, 0, 5), WorldVector.ZERO,
                Rotation.IDENTITY, indefinite, 1);
        assertEquals(Refusal.INVALID_INERTIA, refused(ContactInput.of(tricked, new ContactBody.Fixed(),
                new WorldPoint(0, 1, 0), new WorldVector(1, 0, 0), 0, 1)));
        // Vanishingly small relative to its own scale.
        assertEquals(Refusal.INVALID_INERTIA,
                refused(against(withTensor(ContactFixtures.diagonal(1e10, 1e10, 1e-30)))));
        // Overflowing determinant.
        assertEquals(Refusal.INVALID_INERTIA,
                refused(against(withTensor(ContactFixtures.diagonal(1e200, 1e200, 1e200)))));
    }

    @Test
    void restitutionStepsFrameVersionsAndRangesAreChecked() {
        var a = withMass(5);
        assertEquals(Refusal.NON_FINITE_INPUT, refused(ContactInput.of(a, new ContactBody.Fixed(), P, WEST,
                Double.NaN, 1)));
        assertEquals(Refusal.RESTITUTION_OUT_OF_RANGE,
                refused(ContactInput.of(a, new ContactBody.Fixed(), P, WEST, -0.01, 1)));
        assertEquals(Refusal.RESTITUTION_OUT_OF_RANGE,
                refused(ContactInput.of(a, new ContactBody.Fixed(), P, WEST, 1.01, 1)));
        assertEquals(Refusal.INVALID_STEP, refused(ContactInput.of(a, new ContactBody.Fixed(), P, WEST, 0, 0)));
        assertEquals(Refusal.INVALID_STEP, refused(against(new ContactBody.Free(5, new WorldPoint(-5, 64, 0),
                WorldVector.ZERO, WorldVector.ZERO, Rotation.IDENTITY, UNIT, 0))));
        assertEquals(Refusal.OUT_OF_RANGE, refused(against(free(5, new WorldPoint(-5, 64, 0),
                new WorldVector(ContactMath.MAX_SPEED * 1.01, 0, 0)))));
        assertEquals(Refusal.OUT_OF_RANGE, refused(against(free(5, new WorldPoint(-5, 64, 0), WorldVector.ZERO,
                new WorldVector(0, 0, ContactMath.MAX_ANGULAR_SPEED * 1.01), Rotation.IDENTITY, UNIT))));
        assertEquals(Refusal.OUT_OF_RANGE, refused(against(free(5, new WorldPoint(-2.0e5, 64, 0),
                new WorldVector(1, 0, 0)))));
        assertEquals(Refusal.OUT_OF_RANGE, refused(ContactInput.of(a, new ContactBody.Fixed(),
                new WorldPoint(2.0e8, 0, 0), WEST, 0, 1)));
        assertEquals(Refusal.NON_FINITE_INPUT,
                refused(against(a).withMeasuredNormalImpulse(Double.NaN)));
    }

    @Test
    void anObservationMustDescribeTheSameBodies() {
        var a = withMass(5);
        assertEquals(Refusal.OBSERVATION_INCONSISTENT, refused(against(a).withObservation(
                new ContactObservation(new ContactBody.Fixed(), new ContactBody.Fixed(), 0))));
        assertEquals(Refusal.OBSERVATION_INCONSISTENT, refused(against(a).withObservation(
                new ContactObservation(a, a, 0))));
        assertEquals(Refusal.NON_FINITE_INPUT, refused(against(a).withObservation(
                new ContactObservation(a, new ContactBody.Fixed(), Double.POSITIVE_INFINITY))));
        assertEquals(Refusal.NON_POSITIVE_MASS, refused(against(a).withObservation(
                new ContactObservation(withMass(-3), new ContactBody.Fixed(), 0))));
    }

    @Test
    void anImpliedRestitutionThatOverflowsIsReportedOutsideWithNoValue() {
        // A valid but tiny tensor struck off-axis: m_eff is about 1e-100 kg, so 1e300 N s implies e = infinity.
        var feather = free(1, new WorldPoint(0, 0, 0), new WorldVector(10, 0, 0), WorldVector.ZERO, Rotation.IDENTITY,
                ContactFixtures.diagonal(1e-100, 1e-100, 1e-100));
        ContactTrace trace = solved(ContactInput.of(feather, new ContactBody.Fixed(), new WorldPoint(1, 1, 0), WEST, 0,
                1).withMeasuredNormalImpulse(1e300));
        assertEquals(ContactTrace.ImpulseAgreement.OUTSIDE_RESTITUTION_RANGE, trace.impulseCheck().agreement());
        assertTrue(trace.impulseCheck().impliedRestitution().isEmpty());
        assertEquals(1e300, trace.impulseCheck().measuredNormalImpulse().getAsDouble());
    }

    @Test
    void energyBeyondWholeJoulesSaturatesAndSaysSo() {
        // Two 1e12 kg bodies closing at 2e4 m/s: mu = 5e11, E = 1e20 J, beyond Long.MAX_VALUE joules.
        var a = free(ContactMath.MAX_MASS_KG, new WorldPoint(-50, 0, 0), new WorldVector(1.0e4, 0, 0));
        var b = free(ContactMath.MAX_MASS_KG, new WorldPoint(50, 0, 0), new WorldVector(-1.0e4, 0, 0));
        ContactTrace trace = solved(ContactInput.of(a, b, new WorldPoint(0, 0, 0), WEST, 0, 1));
        assertEquals(1.0e20, trace.ledger().priorNormalEnergy(), 1.0e20 * 1e-12);
        assertTrue(trace.ledger().saturated());
        assertEquals(Long.MAX_VALUE, trace.ledger().authorizedJoules().value());
        // A damaged Cosco at 1,000 m/s into rock is well inside: no saturation, finite and exact to 1e-15.
        ContactTrace cosco = solved(ContactFixtures.ontoGround(1.2e9, 1000, 0));
        assertEquals(6.0e14, cosco.ledger().priorNormalEnergy(), 6.0e14 * 1e-15);
        assertTrue(!cosco.ledger().saturated());
        assertEquals(600_000_000_000_000L, cosco.ledger().authorizedJoules().value());
    }

    @Test
    void farFromTheOriginTheAnswerIsTheSame() {
        Random random = new Random(3);
        for (int i = 0; i < 500; i++) {
            ContactInput near = ContactMathRotationTest.randomPair(random, random.nextDouble());
            WorldVector shift = new WorldVector(2.9e7 - near.point().x(), 0, -2.9e7 - near.point().z());
            ContactInput far = shifted(near, shift);
            ContactTrace a = solved(near);
            ContactTrace b = solved(far);
            assertEquals(a.closingSpeed(), b.closingSpeed(), 1e-6);
            assertEquals(a.effectiveNormalMassKg(), b.effectiveNormalMassKg(), a.effectiveNormalMassKg() * 1e-6);
            assertEquals(a.ledger().idealDissipated(), b.ledger().idealDissipated(),
                    a.ledger().priorNormalEnergy() * 1e-6 + 1);
        }
    }

    @Test
    void garbageNeverThrowsNeverGoesNegativeAndNeverExceedsTheIdealLoss() {
        Random random = new Random(646646);
        double[] wild = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0, -0.0, -1, 1e-300, 1e300,
            Double.MIN_VALUE, Double.MAX_VALUE, 1e12, 1e13, 0.5, 1, 2};
        int solvedCount = 0;
        for (int i = 0; i < 20_000; i++) {
            ContactInput input = garbage(random, wild);
            ContactSolution solution = assertDoesNotThrow(() -> ContactMath.solve(input));
            if (solution instanceof ContactSolution.Solved solved) {
                solvedCount++;
                var ledger = solved.trace().ledger();
                double[] values = {solved.trace().closingSpeed(), solved.trace().effectiveNormalMassKg(),
                    solved.trace().idealNormalImpulse(), ledger.priorNormalEnergy(), ledger.idealRebound(),
                    ledger.idealDissipated(), ledger.tangentialAvailable(), ledger.authorizedDissipated()};
                for (double value : values) {
                    assertTrue(Double.isFinite(value) && value >= 0, () -> "bad value in " + solved.trace());
                }
                assertFinite(solved.trace());
                assertTrue(ledger.authorizedDissipated() <= ledger.idealDissipated());
                assertTrue(ledger.authorizedJoules().value() <= Math.ceil(ledger.authorizedDissipated()));
            }
        }
        assertTrue(solvedCount > 500, "the fuzz must also reach the arithmetic: " + solvedCount);
    }

    /** Every double the trace carries is finite, and every mass, compliance and energy is non-negative. */
    private static void assertFinite(ContactTrace t) {
        var sides = new ContactTrace.Side[] {t.bodyA(), t.bodyB()};
        for (var side : sides) {
            assertTrue(Double.isFinite(side.inverseMass()) && side.inverseMass() >= 0, t::toString);
            assertTrue(Double.isFinite(side.angularCompliance()) && side.angularCompliance() >= 0, t::toString);
            side.massKg().ifPresent(m -> assertTrue(Double.isFinite(m) && m > 0, t::toString));
        }
        double[] values = {t.signedNormalVelocity(), t.slipSpeed(), t.reducedMassKg(), t.effectiveTangentialMassKg(),
            t.restitution()};
        for (double value : values) {
            assertTrue(Double.isFinite(value), t::toString);
        }
        assertTrue(t.reducedMassKg() > 0 && t.effectiveTangentialMassKg() >= 0, t::toString);
        t.impulseCheck().impliedRestitution().ifPresent(e -> assertTrue(Double.isFinite(e), t::toString));
        t.ledger().observed().ifPresent(o -> {
            double[] observed = {o.preKinetic(), o.postKinetic(), o.externalWork(), o.observedDissipated(),
                o.tolerance(), o.unattributed()};
            for (double value : observed) {
                assertTrue(Double.isFinite(value), t::toString);
            }
            assertTrue(o.preKinetic() >= 0 && o.postKinetic() >= 0 && o.unattributed() >= 0, t::toString);
        });
    }

    private static ContactInput garbage(Random random, double[] wild) {
        ContactBody a = random.nextInt(10) == 0 ? new ContactBody.Fixed() : garbageBody(random, wild);
        ContactBody b = random.nextInt(3) == 0 ? new ContactBody.Fixed() : garbageBody(random, wild);
        WorldVector n = random.nextInt(4) == 0
                ? new WorldVector(pick(random, wild, 1), pick(random, wild, 0), 0)
                : ContactMathRotationTest.unit(random);
        double e = random.nextInt(5) == 0 ? wild[random.nextInt(wild.length)] : random.nextDouble();
        ContactInput input = ContactInput.of(a, b, new WorldPoint(100 * random.nextGaussian(), 64, 0), n, e,
                random.nextInt(3) == 0 ? -random.nextInt(3) : 1 + random.nextInt(9));
        if (random.nextBoolean()) {
            ContactBody afterA = random.nextInt(4) == 0 ? garbageBody(random, wild) : a;
            ContactBody afterB = random.nextInt(4) == 0 ? new ContactBody.Fixed() : b;
            input = input.withObservation(new ContactObservation(afterA, afterB,
                    random.nextInt(4) == 0 ? wild[random.nextInt(wild.length)] : 1e6 * random.nextGaussian()));
        }
        if (random.nextBoolean()) {
            input = input.withMeasuredNormalImpulse(random.nextInt(3) == 0 ? wild[random.nextInt(wild.length)]
                    : 1e6 * random.nextGaussian());
        }
        return input;
    }

    private static ContactBody garbageBody(Random random, double[] wild) {
        double mass = random.nextInt(3) == 0 ? wild[random.nextInt(wild.length)] : 1 + 1e6 * random.nextDouble();
        InertiaTensor tensor = random.nextInt(5) == 0 ? nearlySymmetricIndefinite(random)
                : random.nextInt(3) == 0
                ? InertiaTensor.rowMajor(pick(random, wild, 1), pick(random, wild, 0), pick(random, wild, 0),
                        pick(random, wild, 0), pick(random, wild, 1), pick(random, wild, 0), pick(random, wild, 0),
                        pick(random, wild, 0), pick(random, wild, 1))
                : ContactMathRotationTest.randomTensor(random, 1 + random.nextDouble() * 1e6);
        WorldVector velocity = ContactMathRotationTest.unit(random).scaled(random.nextInt(4) == 0
                ? 1e9 * random.nextDouble() : 300 * random.nextDouble());
        WorldVector spin = ContactMathRotationTest.unit(random).scaled(random.nextInt(4) == 0
                ? 1e5 * random.nextDouble() : 2 * random.nextDouble());
        return new ContactBody.Free(mass, new WorldPoint(100 * random.nextGaussian(), 64 + 10 * random.nextGaussian(),
                random.nextInt(6) == 0 ? 1e9 : 10 * random.nextGaussian()), velocity, spin,
                ContactMathRotationTest.randomRotation(random), tensor, random.nextInt(5) == 0 ? 0 : 1);
    }

    /** A symmetric indefinite tensor nudged by an asymmetry inside the symmetry tolerance. */
    private static InertiaTensor nearlySymmetricIndefinite(Random random) {
        double small = 1e-3 * random.nextDouble();
        double off = Math.sqrt(small * (1 - small)) * random.nextDouble() * 1.2;
        double skew = 0.99e-9 * random.nextDouble();
        return InertiaTensor.rowMajor(random.nextDouble() * 1e-16, skew / 2, off, -skew / 2, -small, 0, off, 0,
                1 - small);
    }

    /** A finite wild value (a tensor cannot hold a non-finite one), or the fallback. */
    private static double pick(Random random, double[] wild, double fallback) {
        double value = wild[random.nextInt(wild.length)];
        return Double.isFinite(value) && random.nextBoolean() ? value : fallback;
    }

    private static ContactInput shifted(ContactInput input, WorldVector shift) {
        var a = (ContactBody.Free) input.bodyA();
        var b = (ContactBody.Free) input.bodyB();
        return ContactInput.of(move(a, shift), move(b, shift), input.point().plus(shift), input.normalBToA(),
                input.restitution(), input.contactStep());
    }

    private static ContactBody.Free move(ContactBody.Free body, WorldVector shift) {
        return new ContactBody.Free(body.massKg(), body.centreOfMass().plus(shift), body.linearVelocity(),
                body.angularVelocity(), body.axes(), body.inertiaInModel(), body.frameVersion());
    }
}
