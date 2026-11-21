package dev.voidcraft.model.collision;

import static dev.voidcraft.model.collision.ContactFixtures.ENDEAVOUR_KG;
import static dev.voidcraft.model.collision.ContactFixtures.TEMPEST_KG;
import static dev.voidcraft.model.collision.ContactFixtures.free;
import static dev.voidcraft.model.collision.ContactFixtures.headOn;
import static dev.voidcraft.model.collision.ContactFixtures.ontoGround;
import static dev.voidcraft.model.collision.ContactFixtures.solved;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.ContactTrace.Basis;
import dev.voidcraft.model.collision.ContactTrace.ImpulseAgreement;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Issue #646: the physics joule ledger, its identities, and the budget no later solver may exceed. */
class ContactLedgerTest {

    @Test
    void anElasticReboundDissipatesNothingAndAPerfectlyInelasticOneEverything() {
        var elastic = solved(headOn(ENDEAVOUR_KG, TEMPEST_KG, 100, 1)).ledger();
        assertEquals(0, elastic.idealDissipated());
        assertEquals(elastic.priorNormalEnergy(), elastic.idealRebound());
        assertEquals(0, elastic.authorizedDissipated());
        var inelastic = solved(headOn(ENDEAVOUR_KG, TEMPEST_KG, 100, 0)).ledger();
        assertEquals(inelastic.priorNormalEnergy(), inelastic.idealDissipated());
        assertEquals(0, inelastic.idealRebound());
        // Between the extremes the loss falls monotonically with e, and rebound plus loss is the available energy.
        Random random = new Random(1);
        for (int i = 0; i < 10_000; i++) {
            double e = random.nextDouble();
            var ledger = solved(ContactMathRotationTest.randomPair(random, e)).ledger();
            assertEquals(ledger.priorNormalEnergy(), ledger.idealRebound() + ledger.idealDissipated(),
                    ledger.priorNormalEnergy() * ContactMath.IDENTITY_RELATIVE_TOLERANCE);
            assertTrue(ledger.idealDissipated() <= ledger.priorNormalEnergy());
            assertEquals(Basis.IDEAL_ONLY, ledger.basis());
            assertEquals(ledger.idealDissipated(), ledger.authorizedDissipated());
        }
        double previous = Double.MAX_VALUE;
        for (int step = 0; step <= 100; step++) {
            double loss = solved(headOn(1000, 2000, 10, step / 100.0)).ledger().idealDissipated();
            assertTrue(loss <= previous);
            previous = loss;
        }
    }

    @Test
    void noClosingSpeedMeansNoNewCrashWorkWhateverWasMeasured() {
        // Resting on the ground at the measured noise floor, with a measured "loss" from damping.
        var resting = free(ENDEAVOUR_KG, new WorldPoint(0, 80, 0),
                new WorldVector(0, -ContactMath.RESTING_NOISE_FLOOR, 0));
        var after = free(ENDEAVOUR_KG, new WorldPoint(0, 80, 0), WorldVector.ZERO);
        var input = ContactInput.of(resting, new ContactBody.Fixed(), new WorldPoint(0, 70, 0),
                new WorldVector(0, 1, 0), 0, 1).withObservation(new ContactObservation(after,
                new ContactBody.Fixed(), 0));
        ContactTrace trace = solved(input);
        assertEquals(ContactTrace.Motion.RESTING_NOISE, trace.motion());
        assertEquals(0, trace.closingSpeed());
        assertEquals(0, trace.idealNormalImpulse());
        assertEquals(Basis.NOT_CLOSING, trace.ledger().basis());
        assertEquals(0, trace.ledger().authorizedDissipated());
        assertEquals(Joules.ZERO, trace.ledger().authorizedJoules());
        // Separating bodies likewise, and a support load (positive, at rest) has no closing speed at all.
        assertEquals(0, solved(ontoGround(ENDEAVOUR_KG, -3, 0)).ledger().authorizedDissipated());
        assertEquals(0, solved(ontoGround(ENDEAVOUR_KG, 0, 0)).ledger().authorizedDissipated());
        // Just above the floor it does close.
        ContactTrace above = solved(ontoGround(ENDEAVOUR_KG, 2 * ContactMath.RESTING_NOISE_FLOOR, 0));
        assertEquals(ContactTrace.Motion.CLOSING, above.motion());
        assertTrue(above.ledger().authorizedDissipated() > 0);
    }

    @Test
    void aMeasurementBoundsTheAuthorizedWorkFromBelowAndAboveAndAGainAuthorizesNothing() {
        // 100 kg onto the ground at 10 m/s: E_n = 5,000 J; with e = 0.2 the ideal loss is 4,800 J.
        ContactInput hit = ontoGround(100, 10, 0.2);
        // It actually came back at 5 m/s: 1,250 J kept, 3,750 J lost, less than the ideal 4,800.
        ContactTrace below = solved(hit.withObservation(observedRebound(100, 5, 0)));
        assertEquals(Basis.MEASURED_BELOW_IDEAL, below.ledger().basis());
        assertEquals(3750, below.ledger().authorizedDissipated(), 1e-9);
        assertEquals(0, below.ledger().observed().orElseThrow().unattributed(), 1e-9);
        // It stopped dead: 5,000 J lost, more than the ideal 4,800: the 200 J excess is unattributed, not crush.
        ContactTrace above = solved(hit.withObservation(observedRebound(100, 0, 0)));
        assertEquals(Basis.IDEAL_BELOW_MEASURED, above.ledger().basis());
        assertEquals(4800, above.ledger().authorizedDissipated(), 1e-9);
        assertEquals(200, above.ledger().observed().orElseThrow().unattributed(), 1e-9);
        // It came back at exactly sqrt(0.04) * 10 = 2 m/s: consistent with the ideal model.
        ContactTrace consistent = solved(hit.withObservation(observedRebound(100, 2, 0)));
        assertEquals(Basis.CONSISTENT, consistent.ledger().basis());
        assertEquals(4800, consistent.ledger().authorizedDissipated(), 1e-6);
        // It came back faster than it arrived with no known force: energy gained, nothing authorized.
        ContactTrace gained = solved(hit.withObservation(observedRebound(100, 11, 0)));
        assertEquals(Basis.ENERGY_GAINED, gained.ledger().basis());
        assertEquals(0, gained.ledger().authorizedDissipated());
        assertEquals(0, gained.ledger().observed().orElseThrow().unattributed());
        // The same, but thrust did 2,100 J of work in the window: 5,000 + 2,100 - 6,050 = 1,050 J lost.
        ContactTrace thrust = solved(hit.withObservation(observedRebound(100, 11, 2100)));
        assertEquals(Basis.MEASURED_BELOW_IDEAL, thrust.ledger().basis());
        assertEquals(1050, thrust.ledger().authorizedDissipated(), 1e-9);
        var o = thrust.ledger().observed().orElseThrow();
        assertEquals(o.preKinetic() + o.externalWork(), o.postKinetic() + o.observedDissipated(), 1e-9);
    }

    @Test
    void authorizedPlusUnattributedIsTheMeasuredLossAndNeverMoreThanTheIdealLoss() {
        Random random = new Random(5);
        for (int i = 0; i < 10_000; i++) {
            ContactInput input = ContactMathRotationTest.randomPair(random, random.nextDouble());
            var a = (ContactBody.Free) input.bodyA();
            var b = (ContactBody.Free) input.bodyB();
            // Arbitrary measured outcomes: each body slowed, sped up or turned by random amounts.
            var afterA = jitter(a, random);
            var afterB = jitter(b, random);
            double work = random.nextInt(3) == 0 ? 0 : 1e8 * random.nextGaussian();
            ContactTrace trace = solved(input.withObservation(new ContactObservation(afterA, afterB, work)));
            var ledger = trace.ledger();
            var o = ledger.observed().orElseThrow();
            assertTrue(ledger.authorizedDissipated() >= 0);
            assertTrue(ledger.authorizedDissipated() <= ledger.idealDissipated());
            assertEquals(o.preKinetic() + o.externalWork() - o.postKinetic(), o.observedDissipated());
            if (ledger.basis() == Basis.ENERGY_GAINED) {
                assertEquals(0, ledger.authorizedDissipated());
            } else {
                assertTrue(ledger.authorizedDissipated() <= Math.max(0, o.observedDissipated()));
                assertEquals(Math.max(0, o.observedDissipated()), ledger.authorizedDissipated() + o.unattributed(),
                        Math.max(1, o.preKinetic()) * 1e-12);
            }
        }
    }

    @Test
    void noPairOfAssignmentsEverExceedsThePatchBudget() {
        Random random = new Random(9);
        for (int i = 0; i < 20_000; i++) {
            long authorized = random.nextInt(4) == 0 ? Long.MAX_VALUE : Math.abs(random.nextLong() >>> 1);
            var budget = new ContactWorkBudget(new Joules(authorized));
            long a = randomJoules(random, authorized);
            long b = randomJoules(random, authorized);
            var assignment = budget.assign(new Joules(a), new Joules(b));
            if (assignment instanceof ContactWorkBudget.Granted granted) {
                // Exact: what A and B receive plus what is left is the budget, and both together never exceed it.
                assertEquals(authorized, granted.toA().value() + granted.toB().value() + granted.unassigned().value());
                assertTrue(Long.compareUnsigned(a + b, authorized) <= 0 && a + b >= 0);
            } else {
                assertInstanceOf(ContactWorkBudget.OverBudget.class, assignment);
                // Refused only when the sum really is over (computed without overflow).
                assertTrue(a > authorized - b);
            }
        }
        // The same joule cannot go to both: half each fits, a whole each does not.
        var budget = solved(headOn(1000, 1000, 10, 0)).ledger().budget();
        long whole = budget.authorized().value();
        assertInstanceOf(ContactWorkBudget.Granted.class, budget.assign(new Joules(whole / 2),
                new Joules(whole - whole / 2)));
        assertInstanceOf(ContactWorkBudget.OverBudget.class, budget.assign(new Joules(whole), new Joules(whole)));
        assertInstanceOf(ContactWorkBudget.OverBudget.class, budget.assign(new Joules(whole), new Joules(1)));
    }

    @Test
    void joulesOnlyBecomeEuThroughTheCalibratedBoundary() {
        Joules authorized = solved(ontoGround(ENDEAVOUR_KG, 30, 0)).ledger().authorizedJoules();
        assertEquals(1_124_685_000L, authorized.value());
        // Uncalibrated (the shipped default) refuses: no EU at all.
        assertInstanceOf(MechanicalToGameEnergy.Refused.class,
                MechanicalToGameEnergy.REFUSING.convert(authorized, CollisionLayerKind.MATERIAL));
        var converted = assertInstanceOf(MechanicalToGameEnergy.Converted.class,
                MechanicalToGameEnergy.calibrated(new CollisionCalibration(1, 1, 1000, 1_000_000_000))
                        .convert(authorized, CollisionLayerKind.MATERIAL));
        assertEquals(1_124_685, converted.eu());
        assertEquals(authorized.value(), converted.consumed().value() + converted.remaining().value());
    }

    @Test
    void simultaneousPatchesEachReportTheirOwnIdealEnergyAndMustNotBeSummed() {
        // A wide, heavy-inertia plate lands flat: two patches 40 m either side of its centre. Each patch alone has
        // m_eff close to the whole mass, so the two traces together claim nearly twice the plate's energy.
        double mass = 10_000;
        var plate = free(mass, new WorldPoint(0, 80, 0), new WorldVector(0, -10, 0), WorldVector.ZERO,
                Rotation.IDENTITY, ContactFixtures.diagonal(1.0e11, 1.0e11, 1.0e11));
        var up = new WorldVector(0, 1, 0);
        var left = solved(ContactInput.of(plate, new ContactBody.Fixed(), new WorldPoint(-40, 70, 0), up, 0, 1));
        var right = solved(ContactInput.of(plate, new ContactBody.Fixed(), new WorldPoint(40, 70, 0), up, 0, 1));
        double kinetic = 0.5 * mass * 100;
        assertTrue(left.ledger().priorNormalEnergy() > 0.99 * kinetic);
        assertTrue(left.ledger().priorNormalEnergy() + right.ledger().priorNormalEnergy() > 1.9 * kinetic,
                "summing patches double-counts; C4 #671 divides one body's loss between them");
    }

    @Test
    void aMeasuredImpulseIsComparedNotSubstituted() {
        // 100 kg at 10 m/s onto the ground: m_eff u = 1,000 N s. A measured 1,200 N s implies e = 0.2.
        var within = solved(ontoGround(100, 10, 0.5).withMeasuredNormalImpulse(1200));
        assertEquals(ImpulseAgreement.WITHIN_RESTITUTION_RANGE, within.impulseCheck().agreement());
        assertEquals(0.2, within.impulseCheck().impliedRestitution().getAsDouble(), 1e-12);
        // The ideal impulse is still the candidate restitution's.
        assertEquals(1500, within.idealNormalImpulse(), 1e-9);
        assertEquals(3750, within.ledger().authorizedDissipated(), 1e-9);
        var outside = solved(ontoGround(100, 10, 0.5).withMeasuredNormalImpulse(2600));
        assertEquals(ImpulseAgreement.OUTSIDE_RESTITUTION_RANGE, outside.impulseCheck().agreement());
        var pulled = solved(ontoGround(100, 10, 0.5).withMeasuredNormalImpulse(-50));
        assertEquals(ImpulseAgreement.OUTSIDE_RESTITUTION_RANGE, pulled.impulseCheck().agreement());
        var none = solved(ontoGround(100, 10, 0.5));
        assertEquals(ImpulseAgreement.NOT_MEASURED, none.impulseCheck().agreement());
    }

    private static ContactObservation observedRebound(double mass, double upward, double work) {
        var after = free(mass, new WorldPoint(0, 80, 0), new WorldVector(0, upward, 0));
        return new ContactObservation(after, new ContactBody.Fixed(), work);
    }

    private static ContactBody.Free jitter(ContactBody.Free body, Random random) {
        WorldVector v = body.linearVelocity().scaled(random.nextDouble() * 1.2)
                .plus(ContactMathRotationTest.unit(random).scaled(5 * random.nextDouble()));
        WorldVector w = body.angularVelocity().scaled(random.nextDouble() * 1.2);
        return new ContactBody.Free(body.massKg(), body.centreOfMass(), v, w, body.axes(), body.inertiaInModel(),
                body.frameVersion());
    }

    private static long randomJoules(Random random, long authorized) {
        return switch (random.nextInt(4)) {
            case 0 -> 0;
            case 1 -> Long.MAX_VALUE;
            case 2 -> authorized == Long.MAX_VALUE
                    ? random.nextLong() >>> 1 : Math.floorMod(random.nextLong(), authorized + 1);
            default -> Math.abs(random.nextLong() >>> 1);
        };
    }
}
