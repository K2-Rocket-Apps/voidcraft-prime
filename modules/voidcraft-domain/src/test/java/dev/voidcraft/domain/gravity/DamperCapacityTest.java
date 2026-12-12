package dev.voidcraft.domain.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.gravity.DamperRatings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #682 (D6): a gravity generator's damper by class, served power and health; saturation and recovery. */
class DamperCapacityTest {

    private static final DamperRatings RATINGS = DamperRatings.DEFAULTS;
    private static final ComponentHealth WHOLE = new ComponentHealth(100, 100);
    private static final ComponentHealth HALF = new ComponentHealth(50, 100);
    private static final ComponentHealth GONE = new ComponentHealth(0, 100);
    private static final double EPSILON = 1e-9;

    @Test
    @DisplayName("capacity is the class's rating scaled by served power and by health")
    void capacityByClassPowerAndHealth() {
        DamperCapacity standard = DamperCapacity.of(ComponentGrade.STANDARD, 1.0, WHOLE, RATINGS);
        DamperCapacity capital = DamperCapacity.of(ComponentGrade.CAPITAL, 1.0, WHOLE, RATINGS);
        assertEquals(30.0, standard.acceleration(), EPSILON);
        assertEquals(15.0, standard.pulse(), EPSILON);
        assertEquals(40.0, capital.acceleration(), EPSILON);
        assertEquals(25.0, capital.pulse(), EPSILON);
        assertEquals(capital, DamperCapacity.of(ComponentGrade.SUPERCAPITAL, 1.0, WHOLE, RATINGS));

        DamperCapacity halfPowered = DamperCapacity.of(ComponentGrade.STANDARD, 0.5, WHOLE, RATINGS);
        assertEquals(15.0, halfPowered.acceleration(), EPSILON);
        assertEquals(7.5, halfPowered.pulse(), EPSILON);
        DamperCapacity halfHealth = DamperCapacity.of(ComponentGrade.STANDARD, 1.0, HALF, RATINGS);
        assertEquals(halfPowered, halfHealth);
        DamperCapacity both = DamperCapacity.of(ComponentGrade.STANDARD, 0.5, HALF, RATINGS);
        assertEquals(7.5, both.acceleration(), EPSILON);

        assertEquals(DamperCapacity.NONE, DamperCapacity.of(ComponentGrade.STANDARD, 0.0, WHOLE, RATINGS));
        assertEquals(DamperCapacity.NONE, DamperCapacity.of(ComponentGrade.STANDARD, 1.0, GONE, RATINGS));
        assertEquals(DamperCapacity.NONE, DamperCapacity.of(ComponentGrade.STANDARD, Double.NaN, WHOLE, RATINGS));
        assertFalse(DamperCapacity.NONE.any());
    }

    @Test
    @DisplayName("every acceleration a Helm can command on any hull is held by a healthy damper of either class")
    void ordinaryFlightNeverLeaks() {
        // docs/halcyon.md 20.0 up, docs/uss-tempest.md 14.3 fore, docs/helm-console.md a full key asks 19.6.
        double[] envelope = {20.0, 19.6, 14.47, 14.3, 12.4, 7.24, 4.3, 3.8, 1.9, 0.85};
        for (ComponentGrade grade : new ComponentGrade[] {ComponentGrade.STANDARD, ComponentGrade.CAPITAL}) {
            DamperCapacity healthy = DamperCapacity.of(grade, 1.0, WHOLE, RATINGS);
            for (double acceleration : envelope) {
                assertTrue(healthy.holds(acceleration), grade + " must hold " + acceleration);
            }
        }
        assertThrows(IllegalArgumentException.class,
                () -> new DamperRatings(DamperRatings.ORDINARY_FLIGHT_FLOOR - 0.1, 40.0, 15.0, 25.0, 100, 2_000L),
                "a rating that would let ordinary flight leak is refused");
        assertThrows(IllegalArgumentException.class, () -> new DamperRatings(30.0, 40.0, 0.0, 25.0, 100, 2_000L));
        assertThrows(IllegalArgumentException.class, () -> new DamperRatings(30.0, 40.0, 15.0, 25.0, 0, 2_000L));
    }

    @Test
    @DisplayName("a pulse within headroom is absorbed whatever its peak; past it the rest reaches the crew")
    void pulseAgainstHeadroomAndRating() {
        DamperCapacity damper = DamperCapacity.of(ComponentGrade.STANDARD, 1.0, WHOLE, RATINGS);

        DamperCapacity.Absorption gentle = damper.absorb(5.0, 20.0, damper.pulse(), 1.0);
        assertTrue(gentle.none());
        assertEquals(10.0, gentle.headroomAfter(), EPSILON);

        DamperCapacity.Absorption big = damper.absorb(20.0, 25.0, damper.pulse(), 1.0);
        assertEquals(15.0, big.absorbed(), EPSILON);
        assertEquals(5.0, big.felt(), EPSILON);
        assertEquals(0.0, big.headroomAfter(), EPSILON);

        DamperCapacity.Absorption sharp = damper.absorb(10.0, 600.0, damper.pulse(), 1.0);
        assertTrue(sharp.none(), "a spike within headroom is taken whatever its peak");
        DamperCapacity.Absorption over = damper.absorb(20.0, 1200.0, damper.pulse(), 1.0);
        assertEquals(5.0, over.felt(), EPSILON);
        assertEquals(300.0, over.feltPeak(), EPSILON, "the felt quarter of a 1,200 m/s^2 spike");
        assertFalse(damper.holds(40.0), "a sustained 40 m/s^2 is past a 30 m/s^2 rating");
    }

    @Test
    @DisplayName("a second hit straight after the first is damped less; headroom comes back under power")
    void saturationAndRecovery() {
        DamperCapacity damper = DamperCapacity.of(ComponentGrade.STANDARD, 1.0, WHOLE, RATINGS);
        DamperCapacity.Absorption first = damper.absorb(10.0, 20.0, damper.pulse(), 1.0);
        DamperCapacity.Absorption second = damper.absorb(10.0, 20.0, first.headroomAfter(), 1.0);
        assertTrue(first.none());
        assertEquals(5.0, second.felt(), EPSILON, "only 5 m/s of headroom was left");

        double afterOneSecond = damper.recover(second.headroomAfter(), 1.0, RATINGS.recoveryPermillePerSecond());
        assertEquals(1.5, afterOneSecond, EPSILON, "a tenth of 15 m/s a second");
        assertEquals(15.0, damper.recover(0.0, 60.0, RATINGS.recoveryPermillePerSecond()), EPSILON);
        assertEquals(0.0, DamperCapacity.NONE.recover(0.0, 60.0, RATINGS.recoveryPermillePerSecond()), EPSILON);
    }

    @Test
    @DisplayName("an unserved transient absorbs proportionally less: nothing is free")
    void transientMustBeServed() {
        DamperCapacity damper = DamperCapacity.of(ComponentGrade.STANDARD, 1.0, WHOLE, RATINGS);
        assertEquals(4.0, damper.absorb(8.0, 10.0, damper.pulse(), 0.5).absorbed(), EPSILON);
        assertEquals(8.0, damper.absorb(8.0, 10.0, damper.pulse(), 0.0).felt(), EPSILON);
    }

    @Test
    @DisplayName("the same ram on a healthy, a half-powered and a destroyed generator gives three outcomes")
    void sameRamThreeOutcomes() {
        double pulse = 12.0;
        double peak = 60.0;
        double healthy = feel(DamperCapacity.of(ComponentGrade.STANDARD, 1.0, WHOLE, RATINGS), pulse, peak);
        double halfPowered = feel(DamperCapacity.of(ComponentGrade.STANDARD, 0.5, WHOLE, RATINGS), pulse, peak);
        double destroyed = feel(DamperCapacity.of(ComponentGrade.STANDARD, 1.0, GONE, RATINGS), pulse, peak);
        assertTrue(healthy < halfPowered && halfPowered < destroyed,
                healthy + " < " + halfPowered + " < " + destroyed);
        assertEquals(pulse, destroyed, EPSILON);
    }

    private static double feel(DamperCapacity damper, double pulse, double peak) {
        return damper.absorb(pulse, peak, damper.pulse(), 1.0).felt();
    }
}
