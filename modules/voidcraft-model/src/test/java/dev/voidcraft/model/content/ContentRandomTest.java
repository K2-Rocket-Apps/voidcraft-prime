package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D2: the hash that places every procedural object is generation G1, and G1 is pinned.
 *
 * <p>The golden values below were produced by the first implementation and then frozen. A change
 * to {@link ContentRandom} that alters them re-places every object in every world, so the only
 * legitimate way to make this test pass again is a new generation, not a new number.
 */
class ContentRandomTest {

    private static final long GOLDEN_MIX_OF_ZERO = -2152535657050944081L;
    private static final long GOLDEN_HASH = 3759394088365120137L;

    @Test
    @DisplayName("the generation a key was placed under is read from its path, and a curated key has none")
    void generationOfAKey() {
        CelestialKey generated =
                new CelestialKey("voidcraft", "belt_rocks/g1/-312.88.2");
        assertEquals(OptionalInt.of(1), ObjectGeneration.generationOf(generated));
        assertEquals(OptionalInt.of(99), ObjectGeneration.generationOf(
                new CelestialKey("voidcraft", "a/g99/1.2.3")));
        assertEquals(OptionalInt.empty(), ObjectGeneration.generationOf(
                new CelestialKey("voidcraft", "first_rock")));
        assertEquals(OptionalInt.empty(), ObjectGeneration.generationOf(
                new CelestialKey("voidcraft", "a/g1/x.2.3")));
    }

    @Test
    @DisplayName("unit() is in [0, 1) for extreme hashes")
    void unitIsHalfOpen() {
        assertEquals(0.0, ContentRandom.unit(0L));
        assertTrue(ContentRandom.unit(-1L) < 1.0);
        assertTrue(ContentRandom.unit(Long.MIN_VALUE) >= 0.0);
    }

    @Test
    @DisplayName("every input changes the hash, so no two cells, slots or generations collide trivially")
    void everyInputMatters() {
        long base = ContentRandom.hash(1L, 1, 2L, 3, 4, 5, 0);
        assertNotEquals(base, ContentRandom.hash(2L, 1, 2L, 3, 4, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 2, 2L, 3, 4, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 3L, 3, 4, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 4, 4, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 3, 5, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 3, 4, 6, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 3, 4, 5, 1));
    }

    @Test
    @DisplayName("negative cell indices hash distinctly from their positive mirror")
    void negativeCells() {
        long base = ContentRandom.hash(1L, 1, 2L, 3, 4, 0, 0);
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, -3, 4, 0, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 3, -4, 0, 0));
        assertNotEquals(ContentRandom.hash(1L, 1, 2L, -3, 4, 0, 0), ContentRandom.hash(1L, 1, 2L, 3, -4, 0, 0));
    }

    @Test
    @DisplayName("streams are independent: one slot's draws differ across streams")
    void streamsDiffer() {
        long[] draws = new long[6];
        for (int stream = 0; stream < draws.length; stream++) {
            draws[stream] = ContentRandom.hash(7L, 1, 9L, 10, -10, 2, stream);
        }
        for (int a = 0; a < draws.length; a++) {
            for (int b = a + 1; b < draws.length; b++) {
                assertNotEquals(draws[a], draws[b], "streams " + a + " and " + b + " collided");
            }
        }
    }

    @Test
    @DisplayName("G1 is pinned: these outputs may only change by introducing a new generation")
    void g1IsPinned() {
        assertEquals(GOLDEN_MIX_OF_ZERO, ContentRandom.mix(0L));
        assertEquals(GOLDEN_HASH, ContentRandom.hash(1L, ObjectGeneration.G1, 2L, 3, 4, 0, 0));
    }

    @Test
    @DisplayName("fnv1a matches the published FNV-1a 64-bit test vectors")
    void fnv1aVectors() {
        assertEquals(0xcbf29ce484222325L, ContentRandom.fnv1a(""));
        assertEquals(0xaf63dc4c8601ec8cL, ContentRandom.fnv1a("a"));
        assertEquals(0x85944171f73967e8L, ContentRandom.fnv1a("foobar"));
        assertNotEquals(ContentRandom.fnv1a("voidcraft:rock"), ContentRandom.fnv1a("voidcraft:rocl"));
    }

    @Test
    @DisplayName("only generation 1 is supported, and it is the latest")
    void generations() {
        assertTrue(ObjectGeneration.isSupported(ObjectGeneration.G1));
        assertEquals(ObjectGeneration.G1, ObjectGeneration.LATEST);
        assertTrue(!ObjectGeneration.isSupported(0));
        assertTrue(!ObjectGeneration.isSupported(2));
        assertTrue(!ObjectGeneration.isSupported(-1));
    }
}
