package dev.voidcraft.model.collision;

import static dev.voidcraft.model.collision.ContactFixtures.ENDEAVOUR_KG;
import static dev.voidcraft.model.collision.ContactFixtures.TEMPEST_KG;
import static dev.voidcraft.model.collision.ContactFixtures.free;
import static dev.voidcraft.model.collision.ContactFixtures.headOn;
import static dev.voidcraft.model.collision.ContactFixtures.ontoGround;
import static dev.voidcraft.model.collision.ContactFixtures.solved;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Issue #646's golden values (its detail addendum; master plan sections 3.2 and 3.5), each physics and none balance.
 * {@code scripts/collision-contact-golden.py} computes the same table independently in exact rational arithmetic.
 *
 * <p>Tolerances: masses and energies are compared at a relative 1e-12 against their exact values (double rounding over
 * a dozen operations is near 1e-15), and the rounded values the issue displays at the precision it displays them.
 */
class ContactMathGoldenTest {

    private static final double EXACT = 1.0e-12;

    private static void assertRelative(double expected, double actual, double relative) {
        assertEquals(expected, actual, Math.abs(expected) * relative, () -> "expected " + expected + " got " + actual);
    }

    @Test
    void centreToCentreReducesToTheReducedMass() {
        ContactTrace trace = solved(headOn(ENDEAVOUR_KG, TEMPEST_KG, 1000, 0));
        double reduced = ENDEAVOUR_KG * TEMPEST_KG / (ENDEAVOUR_KG + TEMPEST_KG);
        assertRelative(reduced, trace.reducedMassKg(), EXACT);
        assertEquals(2_474_658.904, trace.reducedMassKg(), 0.0005);
        // The lever arms lie along the normal, so the rotational terms vanish and m_eff is mu exactly.
        assertEquals(0, trace.bodyA().angularCompliance());
        assertEquals(0, trace.bodyB().angularCompliance());
        assertEquals(trace.reducedMassKg(), trace.effectiveNormalMassKg());
    }

    @ParameterizedTest(name = "{0} m/s head-on is {1} GJ")
    @CsvSource({"10, 0.1237, 0.00005", "30, 1.1136, 0.00005", "100, 12.373, 0.0005", "300, 111.36, 0.005",
        "1000, 1237.33, 0.005"})
    void headOnEnergyMatchesTheMasterPlanTable(double speed, double gigajoules, double halfLastDigit) {
        ContactTrace trace = solved(headOn(ENDEAVOUR_KG, TEMPEST_KG, speed, 0));
        double reduced = ENDEAVOUR_KG * TEMPEST_KG / (ENDEAVOUR_KG + TEMPEST_KG);
        assertRelative(0.5 * reduced * speed * speed, trace.ledger().priorNormalEnergy(), EXACT);
        double shown = trace.ledger().priorNormalEnergy() / 1e9;
        assertEquals(gigajoules, shown, halfLastDigit, () -> "shown " + shown);
        assertEquals(speed, trace.closingSpeed());
        assertEquals(ContactTrace.Motion.CLOSING, trace.motion());
    }

    @Test
    void oneThousandMetresASecondIsAboutOnePointTwoFourTerajoulesAvailableNotADamageBudget() {
        ContactTrace trace = solved(headOn(ENDEAVOUR_KG, TEMPEST_KG, 1000, 0.5));
        assertEquals(1.237e12, trace.ledger().priorNormalEnergy(), 0.0005e12);
        // With e = 0.5 a quarter rebounds: the available energy is not what is dissipated.
        assertRelative(0.75 * trace.ledger().priorNormalEnergy(), trace.ledger().idealDissipated(), EXACT);
        assertTrue(trace.ledger().authorizedDissipated() < trace.ledger().priorNormalEnergy());
    }

    @Test
    void aPerfectlyInelasticHitLeavesBothShipsAtTheCommonSpeed() {
        ContactTrace trace = solved(headOn(ENDEAVOUR_KG, TEMPEST_KG, 1000, 0));
        // J acts along the normal (west) on A and east on B.
        double endeavourAfter = 1000 + trace.bodyA().idealImpulse().x() / ENDEAVOUR_KG;
        double tempestAfter = trace.bodyB().idealImpulse().x() / TEMPEST_KG;
        assertEquals(9.8592, endeavourAfter, 0.00005);
        assertEquals(endeavourAfter, tempestAfter, 1e-9);
        assertRelative(ENDEAVOUR_KG * 1000 / (ENDEAVOUR_KG + TEMPEST_KG), tempestAfter, EXACT);
        // Equal and opposite.
        assertEquals(trace.bodyA().idealImpulse().scaled(-1), trace.bodyB().idealImpulse());
    }

    @ParameterizedTest(name = "Endeavour onto rigid ground at {0} m/s is {1} J")
    @CsvSource({"5, 31.24e6, 0.005e6", "10, 124.97e6, 0.005e6", "30, 1.125e9, 0.0005e9", "100, 12.4965e9, 0.00005e9",
        "1000, 1.24965e12, 0.000005e12"})
    void groundTakesTheWholeBodyAsItsMass(double speed, double joules, double shown) {
        ContactTrace trace = solved(ontoGround(ENDEAVOUR_KG, speed, 0));
        assertEquals(ENDEAVOUR_KG, trace.reducedMassKg());
        assertEquals(ENDEAVOUR_KG, trace.effectiveNormalMassKg());
        assertRelative(0.5 * ENDEAVOUR_KG * speed * speed, trace.ledger().priorNormalEnergy(), EXACT);
        assertEquals(joules, trace.ledger().priorNormalEnergy(), shown);
        // The ground's inverse mass is exactly zero, not a large stand-in mass.
        assertEquals(0, trace.bodyB().inverseMass());
        assertTrue(trace.bodyB().massKg().isEmpty());
    }

    @ParameterizedTest(name = "{0} degrees gives a normal fraction of {1}")
    @CsvSource({"0, 1", "30, 0.75", "60, 0.25", "90, 0"})
    void incidenceScalesNormalEnergyByCosineSquared(double degrees, double fraction) {
        double speed = 1000;
        double theta = Math.toRadians(degrees);
        // Falling onto the ground at theta from the normal: normal speed v cos theta, slip v sin theta.
        var a = free(ENDEAVOUR_KG, new WorldPoint(0, 80, 0),
                new WorldVector(speed * Math.sin(theta), -speed * Math.cos(theta), 0));
        var input = ContactInput.of(a, new ContactBody.Fixed(), new WorldPoint(0, 70, 0), new WorldVector(0, 1, 0),
                0, 1);
        ContactTrace trace = solved(input);
        double headOn = 0.5 * ENDEAVOUR_KG * speed * speed;
        assertEquals(fraction, trace.ledger().priorNormalEnergy() / headOn, 1e-12);
        assertEquals(speed * Math.sin(theta), trace.slipSpeed(), 1e-9);
        if (degrees == 90) {
            // Grazing: no normal crush at all (cos 90 degrees rounds to 6e-17, inside the resting noise floor), but
            // the slip is all there for shear later.
            assertTrue(trace.motion() != ContactTrace.Motion.CLOSING);
            assertEquals(0, trace.closingSpeed());
            assertEquals(0, trace.ledger().authorizedDissipated());
            // The slip's effective mass includes the turn it would cause: r x t = (0, -10, 0) x (1, 0, 0) = (0, 0, 10)
            // against the fixture sphere's I = 0.4 m 10^2, so 1/m_t = 1/m + 100 / (40 m) = 3.5 / m.
            assertRelative(ENDEAVOUR_KG / 3.5, trace.effectiveTangentialMassKg(), EXACT);
            assertRelative(headOn / 3.5, trace.ledger().tangentialAvailable(), EXACT);
        }
    }

    @Test
    void sixtyDegreesAtOneThousandSplitsIntoFiveHundredNormalAndEightSixSixTangential() {
        double theta = Math.toRadians(60);
        var a = free(ENDEAVOUR_KG, new WorldPoint(0, 80, 0),
                new WorldVector(1000 * Math.sin(theta), -1000 * Math.cos(theta), 0));
        ContactTrace trace = solved(ContactInput.of(a, new ContactBody.Fixed(), new WorldPoint(0, 70, 0),
                new WorldVector(0, 1, 0), 0, 1));
        assertEquals(500, trace.closingSpeed(), 1e-9);
        assertEquals(866, trace.slipSpeed(), 0.5);
        assertEquals(1000 * Math.sqrt(3) / 2, trace.slipSpeed(), 1e-9);
    }

    @Test
    void tenTimesTheSpeedIsOneHundredTimesTheNormalEnergy() {
        double slow = solved(headOn(ENDEAVOUR_KG, TEMPEST_KG, 30, 0.2)).ledger().priorNormalEnergy();
        double fast = solved(headOn(ENDEAVOUR_KG, TEMPEST_KG, 300, 0.2)).ledger().priorNormalEnergy();
        assertEquals(100, fast / slow, 1e-12);
    }

    @Test
    void aStationaryCentreOfMassStillClosesWhenItsTipSpins() {
        // A at rest, spinning at 2 rad/s about +z; the contact is 1 m above its centre; the wall's normal is +x.
        // omega x r = (0, 0, 2) x (0, 1, 0) = (-2, 0, 0): the tip moves west into the wall at 2 m/s.
        var a = free(2, new WorldPoint(0, 0, 0), WorldVector.ZERO, new WorldVector(0, 0, 2),
                Rotation.IDENTITY, ContactFixtures.diagonal(1, 1, 0.5));
        ContactTrace trace = solved(ContactInput.of(a, new ContactBody.Fixed(), new WorldPoint(0, 1, 0),
                ContactFixtures.EAST, 0, 1));
        assertEquals(new WorldVector(-2, 0, 0), trace.bodyA().pointVelocity());
        assertEquals(2, trace.closingSpeed(), 1e-15);
        // r x n = (0, 1, 0) x (1, 0, 0) = (0, 0, -1): compliance 1 / Izz = 2; 1/m_eff = 1/2 + 2.
        assertEquals(2, trace.bodyA().angularCompliance(), 1e-15);
        assertEquals(0.4, trace.effectiveNormalMassKg(), 1e-15);
        assertEquals(0.5 * 0.4 * 4, trace.ledger().priorNormalEnergy(), 1e-15);
        assertEquals(0.4 * 2, trace.idealNormalImpulse(), 1e-15);
    }
}
