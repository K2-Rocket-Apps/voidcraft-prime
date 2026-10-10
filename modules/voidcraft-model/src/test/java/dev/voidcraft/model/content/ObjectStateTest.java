package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ObjectStateTest {

    private static final CelestialKey KEY = new CelestialKey("voidcraft", "belt_rocks/g1/3.-4.1");

    private static ObjectState state() {
        return new ObjectState(KEY, false, false, 24, 99L, 1_000, 100, -2_000);
    }

    @Test
    @DisplayName("a record keeps the geometry it was begun with: radius, seed and centre block")
    void fields() {
        ObjectState state = state();
        assertEquals(24, state.radiusMetres());
        assertEquals(99L, state.seed());
        assertEquals(1_000, state.centreX());
        assertEquals(100, state.centreY());
        assertEquals(-2_000, state.centreZ());
        assertFalse(state.realized());
        assertFalse(state.modified());
    }

    @Test
    @DisplayName("completing and touching return a new record that differs in one flag and nothing else")
    void withers() {
        ObjectState realized = state().asRealized();
        assertTrue(realized.realized());
        assertFalse(realized.modified());
        assertEquals(state(), new ObjectState(KEY, false, false, 24, 99L, 1_000, 100, -2_000));
        ObjectState touched = realized.asModified();
        assertTrue(touched.realized() && touched.modified());
        assertEquals(realized.radiusMetres(), touched.radiusMetres());
        assertSame(touched, touched.asModified(), "touching twice changes nothing and returns the same record");
        assertSame(realized, realized.asRealized());
    }

    @Test
    @DisplayName("a radius outside 1 to the type ceiling and a centre outside the widest band are refused")
    void bounds() {
        assertThrows(IllegalArgumentException.class, () -> new ObjectState(KEY, false, false, 0, 1L, 0, 0, 0));
        long over = ContentType.MAX_RADIUS_METRES + 1;
        assertThrows(IllegalArgumentException.class, () -> new ObjectState(KEY, false, false, over, 1L, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ObjectState(KEY, false, false, 5, 1L, 0, 640, 0));
        assertThrows(IllegalArgumentException.class, () -> new ObjectState(KEY, false, false, 5, 1L, 0, -385, 0));
        assertEquals(-384, new ObjectState(KEY, false, false, 5, 1L, 0, -384, 0).centreY());
        assertEquals(639, new ObjectState(KEY, false, false, 5, 1L, 0, 639, 0).centreY());
    }

    @Test
    @DisplayName("a key no client could be told about is refused, and so is null")
    void keys() {
        assertThrows(IllegalArgumentException.class, () -> new ObjectState(
                new CelestialKey("voidcraft", "x".repeat(65)), false, false, 5, 1L, 0, 0, 0));
        assertThrows(NullPointerException.class, () -> new ObjectState(null, false, false, 5, 1L, 0, 0, 0));
    }

    @Test
    @DisplayName("a record that is modified but not realized is a player's change to an unfinished object")
    void modifiedBeforeRealized() {
        ObjectState touched = state().asModified();
        assertTrue(touched.modified());
        assertFalse(touched.realized());
        assertTrue(touched.asRealized().realized() && touched.asRealized().modified());
    }
}
