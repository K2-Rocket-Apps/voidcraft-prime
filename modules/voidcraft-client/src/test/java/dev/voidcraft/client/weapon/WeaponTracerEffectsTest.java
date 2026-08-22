package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeaponTracerEffectsTest {

    private static final ModelPoint ORIGIN = new ModelPoint(0, 0, 0);
    private static final ModelPoint ENDPOINT = new ModelPoint(5, 0, 0);

    @Test
    @DisplayName("a freshly accepted tracer is visible at the tick it was accepted")
    void freshTracerIsVisible() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24, 6);

        effects.accept(1L, ORIGIN, ENDPOINT, true, 0, 10L);

        List<WeaponTracerEffects.Tracer> live = effects.tracers(10L);
        assertEquals(1, live.size());
        assertEquals(1L, live.get(0).shipId());
        assertEquals(ORIGIN, live.get(0).origin());
        assertEquals(ENDPOINT, live.get(0).endpoint());
        assertTrue(live.get(0).hit());
    }

    @Test
    @DisplayName("a tracer expires once its lifetime elapses")
    void tracerExpiresAfterItsLifetime() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24, 6);

        effects.accept(1L, ORIGIN, ENDPOINT, true, 0, 10L);

        assertEquals(1, effects.tracers(15L).size(), "still inside its 6-tick lifetime");
        assertEquals(0, effects.tracers(16L).size(), "expired at 16 - 10 == 6");
    }

    @Test
    @DisplayName("accepting past the total cap evicts the oldest tracer")
    void acceptingPastTheCapEvictsOldest() {
        WeaponTracerEffects effects = new WeaponTracerEffects(2, 100);

        effects.accept(1L, ORIGIN, ENDPOINT, true, 0, 0L);
        effects.accept(2L, ORIGIN, ENDPOINT, true, 0, 1L);
        effects.accept(3L, ORIGIN, ENDPOINT, true, 0, 2L);

        List<WeaponTracerEffects.Tracer> live = effects.tracers(2L);
        assertEquals(2, live.size());
        assertEquals(2L, live.get(0).shipId(), "the oldest (ship 1) must have been evicted");
        assertEquals(3L, live.get(1).shipId());
    }

    @Test
    @DisplayName("remainingFraction is 1 at spawn and approaches 0 as the tracer ages")
    void remainingFractionDecaysToZero() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24, 4);
        effects.accept(1L, ORIGIN, ENDPOINT, true, 0, 0L);

        WeaponTracerEffects.Tracer tracer = effects.tracers(0L).get(0);

        assertEquals(1.0, tracer.remainingFraction(0L, 0.0f));
        assertEquals(0.5, tracer.remainingFraction(2L, 0.0f), 1.0e-9);
        assertEquals(0.0, tracer.remainingFraction(4L, 0.0f));
    }

    @Test
    @DisplayName("clear drops every tracer regardless of age")
    void clearDropsEverything() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24, 100);
        effects.accept(1L, ORIGIN, ENDPOINT, true, 0, 0L);

        effects.clear();

        assertEquals(0, effects.tracers(0L).size());
    }

    @Test
    @DisplayName("a non-positive cap or lifetime is refused")
    void nonPositiveBoundsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerEffects(0, 6));
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerEffects(24, 0));
    }
}
