package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.celestial.CelestialKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DistributionTest {

    private static final CelestialKey REGION = new CelestialKey("voidcraft", "cradle");
    private static final CelestialKey TYPE = new CelestialKey("voidcraft", "rock");

    private static Distribution distribution(String path, int densityMilli, int slots) {
        return new Distribution(new CelestialKey("voidcraft", path), REGION, TYPE, densityMilli, slots, 11L);
    }

    @Test
    @DisplayName("the cell is 512 m and the slot, density and path caps are the ADR's")
    void constants() {
        assertEquals(512, Distribution.CELL_METRES);
        assertEquals(8, Distribution.MAX_SLOTS);
        assertEquals(1, Distribution.MIN_DENSITY_MILLI);
        assertEquals(4_000, Distribution.MAX_DENSITY_MILLI);
        assertEquals(24, Distribution.MAX_PATH_CHARS);
    }

    @Test
    @DisplayName("a path of 25 characters is refused and 24 is accepted, so a generated key stays under 64")
    void pathLength() {
        assertThrows(IllegalArgumentException.class, () -> distribution("a".repeat(25), 500, 2));
        assertDoesNotThrow(() -> distribution("a".repeat(24), 500, 2));
    }

    @Test
    @DisplayName("slots must be between 1 and 8")
    void slots() {
        assertThrows(IllegalArgumentException.class, () -> distribution("d", 500, 0));
        assertThrows(IllegalArgumentException.class, () -> distribution("d", 500, 9));
        assertDoesNotThrow(() -> distribution("d", 500, 1));
        assertDoesNotThrow(() -> distribution("d", 500, 8));
    }

    @Test
    @DisplayName("density must be between 0.001 and 4.0 expected objects per cell")
    void density() {
        assertThrows(IllegalArgumentException.class, () -> distribution("d", 0, 4));
        assertThrows(IllegalArgumentException.class, () -> distribution("d", 4_001, 8));
        assertDoesNotThrow(() -> distribution("d", 1, 4));
        assertDoesNotThrow(() -> distribution("d", 4_000, 8));
    }

    @Test
    @DisplayName("a slot can hold at most one object, so density cannot exceed 1000 per slot")
    void densityPerSlot() {
        assertThrows(IllegalArgumentException.class, () -> distribution("d", 2_000, 1));
        assertDoesNotThrow(() -> distribution("d", 2_000, 2));
        assertDoesNotThrow(() -> distribution("d", 1_000, 1));
    }

    @Test
    @DisplayName("a longest valid path produces a replicable key under the wire cap")
    void generatedKeyFits() {
        String longest = "a".repeat(Distribution.MAX_PATH_CHARS);
        String generatedPath = longest + "/g" + Integer.MAX_VALUE + "/" + Integer.MIN_VALUE + "." + Integer.MIN_VALUE
                + "." + (Distribution.MAX_SLOTS - 1);
        CelestialKey key = new CelestialKey("voidcraft", generatedPath);
        assertEquals(true, generatedPath.length() <= CelestialKey.MAX_REPLICABLE_PART_CHARS,
                "even the extreme generated path is " + generatedPath.length() + " characters");
        assertEquals(true, key.isReplicable());
    }
}
