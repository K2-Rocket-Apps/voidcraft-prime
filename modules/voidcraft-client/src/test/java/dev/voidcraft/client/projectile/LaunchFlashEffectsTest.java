package dev.voidcraft.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.projectile.LaunchFlashStyle;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LaunchFlashEffectsTest {

    @Test
    @DisplayName("a launch flash is visible at the position and tick it was accepted")
    void aFlashIsVisibleWhereItWasAccepted() {
        LaunchFlashEffects effects = new LaunchFlashEffects(8);

        assertTrue(effects.accept(42L, 1, 1.5, 2.5, 3.5, 10L));

        List<LaunchFlashEffects.Flash> live = effects.flashes(10L);
        assertEquals(1, live.size());
        assertEquals(42L, live.get(0).projectileVisualId());
        assertEquals(1, live.get(0).munitionKindOrdinal());
        assertEquals(1.5, live.get(0).worldX());
        assertEquals(2.5, live.get(0).worldY());
        assertEquals(3.5, live.get(0).worldZ());
    }

    @Test
    @DisplayName("a flash lives exactly the style's lifetime and fades from 1 to 0")
    void aFlashLivesItsStyledLifetime() {
        LaunchFlashEffects effects = new LaunchFlashEffects(8);
        effects.accept(1L, 0, 0, 0, 0, 100L);
        LaunchFlashEffects.Flash flash = effects.flashes(100L).get(0);

        assertEquals(1.0, flash.remainingFraction(100L, 0.0), 1e-9);
        assertEquals(0.5, flash.remainingFraction(100L + LaunchFlashStyle.LIFETIME_TICKS / 2, 0.0), 1e-9);
        assertEquals(1, effects.activeCount(100L + LaunchFlashStyle.LIFETIME_TICKS - 1));
        assertEquals(0, effects.activeCount(100L + LaunchFlashStyle.LIFETIME_TICKS));
        assertEquals(0.0, flash.remainingFraction(100L + LaunchFlashStyle.LIFETIME_TICKS, 0.0), 1e-9);
    }

    @Test
    @DisplayName("a launch is never deduplicated by round id, unlike a kill flash")
    void launchesAreNeverDeduplicated() {
        LaunchFlashEffects effects = new LaunchFlashEffects(8);

        assertTrue(effects.accept(5L, 0, 0, 0, 0, 0L));
        assertTrue(effects.accept(5L, 0, 0, 0, 0, 0L),
                "a server never legitimately launches the same visual id twice, so this store does "
                        + "not need to guard against it the way InterceptFlashEffects does");

        assertEquals(2, effects.activeCount(0L));
    }

    @Test
    @DisplayName("past the cap the oldest flash is evicted first")
    void pastTheCapTheOldestIsEvictedFirst() {
        LaunchFlashEffects effects = new LaunchFlashEffects(3);

        for (long id = 0; id < 5; id++) {
            effects.accept(id, 0, id, 0, 0, 0L);
        }

        List<LaunchFlashEffects.Flash> live = effects.flashes(0L);
        assertEquals(3, live.size());
        assertEquals(2L, live.get(0).projectileVisualId());
        assertEquals(4L, live.get(2).projectileVisualId());
    }

    @Test
    @DisplayName("the shipped default cap is the style's own")
    void theDefaultCapIsTheStyles() {
        LaunchFlashEffects effects = new LaunchFlashEffects();

        for (long id = 0; id < LaunchFlashStyle.MAX_ACTIVE_FLASHES * 3L; id++) {
            effects.accept(id, 0, 0, 0, 0, 0L);
        }

        assertEquals(LaunchFlashStyle.MAX_ACTIVE_FLASHES, effects.activeCount(0L));
    }

    @Test
    @DisplayName("a non-finite position is refused and stores nothing")
    void aNonFinitePositionIsRefused() {
        LaunchFlashEffects effects = new LaunchFlashEffects(8);

        assertFalse(effects.accept(1L, 0, Double.NaN, 0, 0, 0L));
        assertFalse(effects.accept(2L, 0, 0, Double.POSITIVE_INFINITY, 0, 0L));
        assertFalse(effects.accept(3L, 0, 0, 0, Double.NEGATIVE_INFINITY, 0L));

        assertEquals(0, effects.activeCount(0L));
    }

    @Test
    @DisplayName("clear drops every flash, for a disconnect")
    void clearDropsEverything() {
        LaunchFlashEffects effects = new LaunchFlashEffects(8);
        effects.accept(1L, 0, 0, 0, 0, 0L);

        effects.clear();

        assertEquals(0, effects.activeCount(0L));
    }

    @Test
    @DisplayName("a non-positive cap is refused")
    void nonPositiveCapIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new LaunchFlashEffects(0));
        assertThrows(IllegalArgumentException.class, () -> new LaunchFlashEffects(-1));
    }
}
