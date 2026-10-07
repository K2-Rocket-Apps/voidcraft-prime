package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D10: the ion current's strength, its field and its direction, all arithmetic.
 */
class IonCurrentTest {

    @Test
    @DisplayName("the strength is the approved 0.3 m/s^2, which is 0.3 / 400 metres per tick per tick")
    void strength() {
        assertEquals(0.3, IonCurrent.STRENGTH_METRES_PER_SECOND_SQUARED, 0.0);
        assertEquals(0.3 / 400.0, IonCurrent.STRENGTH_PER_TICK_SQUARED, 0.0);
        assertEquals(0.00075, IonCurrent.STRENGTH_PER_TICK_SQUARED, 1.0e-15);
    }

    @Test
    @DisplayName("the direction is a unit vector in the horizontal plane, for any seed")
    void unitAndHorizontal() {
        for (long seed = -5_000; seed < 5_000; seed++) {
            WorldVector direction = IonCurrent.direction(seed * 0x9E3779B97F4A7C15L);
            assertEquals(1.0, direction.length(), 1.0e-12);
            assertEquals(0.0, direction.y(), 0.0, "a vertical term would carry a drifting player into the void");
        }
    }

    @Test
    @DisplayName("the direction is a pure function of the seed: the same seed is bit-identical, a neighbour differs")
    void pureFunctionOfTheSeed() {
        for (long seed : new long[] {0L, 1L, -1L, 12345L, Long.MAX_VALUE, Long.MIN_VALUE}) {
            WorldVector first = IonCurrent.direction(seed);
            WorldVector second = IonCurrent.direction(seed);
            assertEquals(Double.doubleToLongBits(first.x()), Double.doubleToLongBits(second.x()));
            assertEquals(Double.doubleToLongBits(first.z()), Double.doubleToLongBits(second.z()));
        }
        assertNotEquals(IonCurrent.direction(1L), IonCurrent.direction(2L));
    }

    @Test
    @DisplayName("a golden pins the algorithm: a change to it re-aims every current in every world")
    void golden() {
        WorldVector direction = IonCurrent.direction(12345L);
        assertEquals(GOLDEN_X, direction.x(), 1.0e-12);
        assertEquals(GOLDEN_Z, direction.z(), 1.0e-12);
    }

    /** Worked out independently of the Java: SplitMix64 of (12345 xor the salt), the top 53 bits, times 2 pi. */
    private static final double GOLDEN_X = -0.8083617750704719;
    private static final double GOLDEN_Z = -0.5886860288854457;

    @Test
    @DisplayName("directions are spread: every quadrant of the plane holds at least a fifth of 10,000 seeds")
    void spread() {
        int[] quadrants = new int[4];
        for (long seed = 0; seed < 10_000; seed++) {
            WorldVector direction = IonCurrent.direction(seed);
            quadrants[(direction.x() >= 0 ? 0 : 1) + (direction.z() >= 0 ? 0 : 2)]++;
        }
        for (int count : quadrants) {
            assertTrue(count >= 2_000, "a quadrant holds " + count);
        }
    }

    @Test
    @DisplayName("the acceleration is the direction at exactly the per-tick strength")
    void acceleration() {
        for (long seed : new long[] {3L, 99L, -7L}) {
            WorldVector acceleration = IonCurrent.accelerationPerTick(seed);
            assertEquals(IonCurrent.STRENGTH_PER_TICK_SQUARED, acceleration.length(), 1.0e-15);
            WorldVector direction = IonCurrent.direction(seed);
            assertEquals(direction.x() * IonCurrent.STRENGTH_PER_TICK_SQUARED, acceleration.x(), 1.0e-18);
            assertEquals(0.0, acceleration.y(), 0.0);
        }
    }

    @Test
    @DisplayName("the field holds a point at its centre and at exactly its radius, and not a metre outside it")
    void field() {
        WorldPoint centre = new WorldPoint(150_000.5, 128.5, 400.5);
        long radius = 96;
        assertTrue(IonCurrent.contains(centre, radius, centre));
        assertTrue(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5 + 96.0, 128.5, 400.5)));
        assertTrue(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5 + 95.999, 128.5, 400.5)));
        assertFalse(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5 + 96.001, 128.5, 400.5)));
        assertFalse(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5 + 97.0, 128.5, 400.5)));
        assertFalse(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5, 128.5 + 97.0, 400.5)));
        assertFalse(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5, 128.5, 400.5 - 97.0)));
        assertTrue(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5, 128.5 - 95.0, 400.5)));
        // A diagonal 96 m away in the plane is on the sphere's edge only if it is exactly 96 m long.
        double edge = 96.0 / Math.sqrt(2.0);
        assertTrue(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5 + edge * 0.999, 128.5 + edge * 0.999,
                400.5)));
        assertFalse(IonCurrent.contains(centre, radius, new WorldPoint(150_000.5 + edge * 1.01, 128.5 + edge * 1.01,
                400.5)));
    }
}
