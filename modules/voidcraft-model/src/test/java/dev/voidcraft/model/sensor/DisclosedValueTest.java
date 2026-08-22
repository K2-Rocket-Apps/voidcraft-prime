package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DisclosedValueTest {

    @Test
    @DisplayName("absence is an omitted field, never a false existence")
    void existenceIsAlwaysTrue() {
        assertThrows(IllegalArgumentException.class, () -> new DisclosedValue.Existence(false));
        assertTrue(DisclosedValue.Existence.PRESENT.present());
    }

    @Test
    @DisplayName("a bucket index outside its own scale cannot be built")
    void bucketBounds() {
        assertThrows(IllegalArgumentException.class, () -> new DisclosedValue.Bucket(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new DisclosedValue.Bucket(-1, 4));
        assertThrows(IllegalArgumentException.class, () -> new DisclosedValue.Bucket(4, 4));
        assertEquals(3, new DisclosedValue.Bucket(3, 4).index());
    }

    @Test
    @DisplayName("a vector must actually be on the grid it claims")
    void quantumIsEnforced() {
        assertThrows(IllegalArgumentException.class,
                () -> new DisclosedValue.Vector(1601L, 0L, 0L, 1600));
        assertThrows(IllegalArgumentException.class,
                () -> new DisclosedValue.Vector(0L, 0L, 0L, 0));
        DisclosedValue.Vector snapped = new DisclosedValue.Vector(-3200L, 1600L, 0L, 1600);
        assertFalse(snapped.isFullResolution());
        assertTrue(new DisclosedValue.Vector(7L, -3L, 11L, 1).isFullResolution());
    }
}
