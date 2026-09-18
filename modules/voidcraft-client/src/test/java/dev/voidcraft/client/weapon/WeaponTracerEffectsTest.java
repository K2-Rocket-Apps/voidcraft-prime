package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeaponTracerEffectsTest {

    private static final ModelPoint ORIGIN = new ModelPoint(0, 0, 0);
    private static final ModelPoint ENDPOINT = new ModelPoint(5, 0, 0);
    private static final int BEAM = WeaponKind.BEAM.ordinal();
    private static final int SPINAL = WeaponKind.SPINAL.ordinal();
    private static final WeaponTracerStyle BEAM_STYLE = WeaponTracerStyle.forKind(WeaponKind.BEAM);
    private static final WeaponTracerStyle SPINAL_STYLE =
            WeaponTracerStyle.forKind(WeaponKind.SPINAL);

    @Test
    @DisplayName("a freshly accepted tracer is visible at the tick it was accepted")
    void freshTracerIsVisible() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);

        effects.accept(1L, ORIGIN, ENDPOINT, true, BEAM, 10L);

        List<WeaponTracerEffects.Tracer> live = effects.tracers(10L);
        assertEquals(1, live.size());
        assertEquals(1L, live.get(0).shipId());
        assertEquals(ORIGIN, live.get(0).origin());
        assertEquals(ENDPOINT, live.get(0).endpoint());
        assertTrue(live.get(0).hit());
    }

    @Test
    @DisplayName("a tracer takes its lifetime from its own weapon kind's style")
    void tracerLifetimeComesFromTheKindStyle() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);

        effects.accept(1L, ORIGIN, ENDPOINT, true, BEAM, 0L);
        effects.accept(2L, ORIGIN, ENDPOINT, true, SPINAL, 0L);

        List<WeaponTracerEffects.Tracer> live = effects.tracers(0L);
        assertEquals(BEAM_STYLE.lifetimeTicks(), live.get(0).lifetimeTicks());
        assertEquals(SPINAL_STYLE.lifetimeTicks(), live.get(1).lifetimeTicks());
        assertEquals(BEAM_STYLE.flashLifetimeTicks(), live.get(0).flashLifetimeTicks());
        assertEquals(SPINAL_STYLE.flashLifetimeTicks(), live.get(1).flashLifetimeTicks());
    }

    @Test
    @DisplayName("a tracer expires once its own lifetime elapses")
    void tracerExpiresAfterItsLifetime() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);
        long life = BEAM_STYLE.lifetimeTicks();

        effects.accept(1L, ORIGIN, ENDPOINT, true, BEAM, 10L);

        assertEquals(1, effects.tracers(10L + life - 1).size(), "still inside its lifetime");
        assertEquals(0, effects.tracers(10L + life).size(), "expired exactly at its lifetime");
    }

    @Test
    @DisplayName("a short-lived tracer behind a longer-lived one is still pruned")
    void mixedLifetimesArePrunedIndependently() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);
        // The spinal is older but longer-lived, so it is still live at the tick the younger beam
        // has already expired: a prune that stopped at the first unexpired head would leak it.
        effects.accept(1L, ORIGIN, ENDPOINT, true, SPINAL, 0L);
        effects.accept(2L, ORIGIN, ENDPOINT, true, BEAM, 1L);
        long whenBeamHasGone = 1L + BEAM_STYLE.lifetimeTicks();
        assertTrue(
                whenBeamHasGone < SPINAL_STYLE.lifetimeTicks(),
                "fixture only holds while the spinal outlives a beam fired a tick later");

        List<WeaponTracerEffects.Tracer> live = effects.tracers(whenBeamHasGone);

        assertEquals(1, live.size());
        assertEquals(1L, live.get(0).shipId(), "only the spinal may remain");
    }

    @Test
    @DisplayName("accepting past the total cap evicts the oldest tracer")
    void acceptingPastTheCapEvictsOldest() {
        WeaponTracerEffects effects = new WeaponTracerEffects(2);

        effects.accept(1L, ORIGIN, ENDPOINT, true, BEAM, 0L);
        effects.accept(2L, ORIGIN, ENDPOINT, true, BEAM, 0L);
        effects.accept(3L, ORIGIN, ENDPOINT, true, BEAM, 0L);

        List<WeaponTracerEffects.Tracer> live = effects.tracers(0L);
        assertEquals(2, live.size());
        assertEquals(2L, live.get(0).shipId(), "the oldest (ship 1) must have been evicted");
        assertEquals(3L, live.get(1).shipId());
    }

    @Test
    @DisplayName("a storm of fire never drives the live set past the cap")
    void sustainedFireStaysInsideTheCap() {
        WeaponTracerEffects effects = new WeaponTracerEffects();

        for (int shot = 0; shot < 10_000; shot++) {
            effects.accept(shot % 7, ORIGIN, ENDPOINT, shot % 2 == 0, shot % 2, 500L);
        }

        // The quad side of this bound is asserted against real geometry, from a real saturated
        // store, in WeaponBeamHeadroomTest; multiplying by the constant here would only restate
        // the constant's own definition.
        assertEquals(WeaponTracerStyle.MAX_ACTIVE_TRACERS, effects.activeCount(500L));
        assertEquals(
                WeaponTracerStyle.MAX_ACTIVE_TRACERS, effects.tracers(500L).size(),
                "the live list and the count must agree after a storm of fire");
    }

    @Test
    @DisplayName("remainingFraction is 1 at spawn and reaches 0 exactly at expiry")
    void remainingFractionDecaysToZero() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);
        effects.accept(1L, ORIGIN, ENDPOINT, true, BEAM, 0L);
        long life = BEAM_STYLE.lifetimeTicks();

        WeaponTracerEffects.Tracer tracer = effects.tracers(0L).get(0);

        assertEquals(1.0, tracer.remainingFraction(0L, 0.0));
        assertEquals(0.5, tracer.remainingFraction(life / 2, 0.0), 1.0e-9);
        assertEquals(0.0, tracer.remainingFraction(life, 0.0));
    }

    @Test
    @DisplayName("the flash fades out on its own shorter clock, before the beam does")
    void flashFadesBeforeTheBeam() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);
        effects.accept(1L, ORIGIN, ENDPOINT, true, BEAM, 0L);
        WeaponTracerEffects.Tracer tracer = effects.tracers(0L).get(0);
        long flashLife = BEAM_STYLE.flashLifetimeTicks();

        assertEquals(1.0, tracer.flashRemainingFraction(0L, 0.0));
        assertEquals(0.0, tracer.flashRemainingFraction(flashLife, 0.0), "flash is gone");
        assertTrue(
                tracer.remainingFraction(flashLife, 0.0) > 0.0,
                "the beam must still be visible after its flash has gone");
    }

    @Test
    @DisplayName("an unknown weapon-kind ordinal falls back to the beam style rather than throwing")
    void unknownOrdinalFallsBackToBeam() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);

        effects.accept(1L, ORIGIN, ENDPOINT, true, 999, 0L);

        WeaponTracerEffects.Tracer tracer = effects.tracers(0L).get(0);
        assertEquals(BEAM_STYLE.lifetimeTicks(), tracer.lifetimeTicks());
    }

    @Test
    @DisplayName("a miss is stored as a miss, so no spark burst can be inferred from it later")
    void missIsStoredAsAMiss() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);

        effects.accept(1L, ORIGIN, ENDPOINT, false, BEAM, 0L);

        assertFalse(effects.tracers(0L).get(0).hit());
    }

    @Test
    @DisplayName("clear drops every tracer regardless of age")
    void clearDropsEverything() {
        WeaponTracerEffects effects = new WeaponTracerEffects(24);
        effects.accept(1L, ORIGIN, ENDPOINT, true, SPINAL, 0L);

        effects.clear();

        assertEquals(0, effects.tracers(0L).size());
        assertEquals(0, effects.activeCount(0L));
    }

    @Test
    @DisplayName("the shipped default cap is the one the quad budget allows")
    void shippedDefaultCapMatchesTheQuadBudget() {
        WeaponTracerEffects effects = new WeaponTracerEffects();

        for (int shot = 0; shot < 100; shot++) {
            effects.accept(1L, ORIGIN, ENDPOINT, true, BEAM, 0L);
        }

        assertEquals(WeaponTracerStyle.MAX_ACTIVE_TRACERS, effects.activeCount(0L));
    }

    @Test
    @DisplayName("a non-positive cap is refused")
    void nonPositiveCapIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerEffects(0));
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerEffects(-1));
    }
}
