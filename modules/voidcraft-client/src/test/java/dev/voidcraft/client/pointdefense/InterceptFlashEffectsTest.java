package dev.voidcraft.client.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.pointdefense.InterceptFlashStyle;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InterceptFlashEffectsTest {

    @Test
    @DisplayName("a kill flash is visible at the position and tick it was accepted")
    void aFlashIsVisibleWhereItWasAccepted() {
        InterceptFlashEffects effects = new InterceptFlashEffects(8);

        assertTrue(effects.accept(42L, 1.5, 2.5, 3.5, 10L));

        List<InterceptFlashEffects.Flash> live = effects.flashes(10L);
        assertEquals(1, live.size());
        assertEquals(42L, live.get(0).projectileVisualId());
        assertEquals(1.5, live.get(0).worldX());
        assertEquals(2.5, live.get(0).worldY());
        assertEquals(3.5, live.get(0).worldZ());
    }

    @Test
    @DisplayName("a flash lives exactly the style's lifetime and fades from 1 to 0")
    void aFlashLivesItsStyledLifetime() {
        InterceptFlashEffects effects = new InterceptFlashEffects(8);
        effects.accept(1L, 0, 0, 0, 100L);
        InterceptFlashEffects.Flash flash = effects.flashes(100L).get(0);

        assertEquals(1.0, flash.remainingFraction(100L, 0.0), 1e-9);
        assertEquals(0.5, flash.remainingFraction(100L + InterceptFlashStyle.LIFETIME_TICKS / 2, 0.0), 1e-9);
        assertEquals(1, effects.activeCount(100L + InterceptFlashStyle.LIFETIME_TICKS - 1));
        assertEquals(0, effects.activeCount(100L + InterceptFlashStyle.LIFETIME_TICKS));
        assertEquals(0.0, flash.remainingFraction(100L + InterceptFlashStyle.LIFETIME_TICKS, 0.0), 1e-9);
    }

    @Test
    @DisplayName("one round is flashed once, however many times it is reported")
    void oneRoundIsFlashedOnce() {
        InterceptFlashEffects effects = new InterceptFlashEffects(8);

        assertTrue(effects.accept(5L, 0, 0, 0, 0L));
        assertFalse(effects.accept(5L, 0, 0, 0, 0L), "a repeat of the same committed kill");
        assertFalse(effects.accept(5L, 9, 9, 9, 1L), "and a second position for it is not a second kill");

        assertEquals(1, effects.activeCount(1L));
    }

    @Test
    @DisplayName("a round already flashed stays flashed after its flash has expired")
    void aFlashedRoundStaysFlashedAfterItsFlashExpires() {
        InterceptFlashEffects effects = new InterceptFlashEffects(8);
        effects.accept(5L, 0, 0, 0, 0L);
        long later = InterceptFlashStyle.LIFETIME_TICKS * 3;

        assertFalse(effects.accept(5L, 0, 0, 0, later),
                "a late duplicate of a kill already shown must not flash again");
        assertEquals(0, effects.activeCount(later));
    }

    @Test
    @DisplayName("the memory of flashed rounds is bounded, and forgets the oldest first")
    void theRememberedRoundsAreBounded() {
        InterceptFlashEffects effects = new InterceptFlashEffects(8);
        long window = InterceptFlashEffects.MAX_REMEMBERED_ROUNDS;

        for (long round = 0; round < window; round++) {
            effects.accept(round, 0, 0, 0, 0L);
        }
        assertFalse(effects.accept(0L, 0, 0, 0, 0L), "still inside the window, so still remembered");
        effects.accept(window, 0, 0, 0, 0L);

        assertTrue(effects.accept(0L, 0, 0, 0, 0L),
                "one round past the window and the oldest is forgotten, so the memory does not grow with a session");
        assertFalse(effects.accept(window, 0, 0, 0, 0L), "while a recent one is still remembered");
    }

    @Test
    @DisplayName("past the cap the oldest flash is evicted first")
    void pastTheCapTheOldestIsEvictedFirst() {
        InterceptFlashEffects effects = new InterceptFlashEffects(3);

        for (long id = 0; id < 5; id++) {
            effects.accept(id, id, 0, 0, 0L);
        }

        List<InterceptFlashEffects.Flash> live = effects.flashes(0L);
        assertEquals(3, live.size());
        assertEquals(2L, live.get(0).projectileVisualId());
        assertEquals(4L, live.get(2).projectileVisualId());
    }

    @Test
    @DisplayName("the shipped default cap is the style's own")
    void theDefaultCapIsTheStyles() {
        InterceptFlashEffects effects = new InterceptFlashEffects();

        for (long id = 0; id < InterceptFlashStyle.MAX_ACTIVE_FLASHES * 3L; id++) {
            effects.accept(id, 0, 0, 0, 0L);
        }

        assertEquals(InterceptFlashStyle.MAX_ACTIVE_FLASHES, effects.activeCount(0L));
    }

    @Test
    @DisplayName("a non-finite position is refused and stores nothing")
    void aNonFinitePositionIsRefused() {
        InterceptFlashEffects effects = new InterceptFlashEffects(8);

        assertFalse(effects.accept(1L, Double.NaN, 0, 0, 0L));
        assertFalse(effects.accept(2L, 0, Double.POSITIVE_INFINITY, 0, 0L));
        assertFalse(effects.accept(3L, 0, 0, Double.NEGATIVE_INFINITY, 0L));

        assertEquals(0, effects.activeCount(0L));
        assertTrue(effects.accept(1L, 0, 0, 0, 0L), "a refused round is not remembered as flashed");
    }

    @Test
    @DisplayName("clear forgets flashes and rounds alike, for a disconnect")
    void clearForgetsEverything() {
        InterceptFlashEffects effects = new InterceptFlashEffects(8);
        effects.accept(1L, 0, 0, 0, 0L);

        effects.clear();

        assertEquals(0, effects.activeCount(0L));
        assertTrue(effects.accept(1L, 0, 0, 0, 0L), "a new session may reuse a round id");
    }
}
