package dev.voidcraft.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.projectile.ImpactEffectStyle;
import dev.voidcraft.model.projectile.ImpactPresentationKind;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ImpactEffectsTest {

    @Test
    @DisplayName("an impact is visible at the position and tick it was accepted")
    void anImpactIsVisibleWhereItWasAccepted() {
        ImpactEffects effects = new ImpactEffects(8);

        assertTrue(effects.accept(
                42L, ImpactPresentationKind.IMPACT, MunitionKind.TORPEDO.ordinal(), 1.5, 2.5, 3.5, 10L));

        List<ImpactEffects.Sequence> live = effects.sequences(10L);
        assertEquals(1, live.size());
        assertEquals(42L, live.get(0).projectileVisualId());
        assertEquals(ImpactPresentationKind.IMPACT, live.get(0).kind());
        assertEquals(1.5, live.get(0).worldX());
        assertEquals(2.5, live.get(0).worldY());
        assertEquals(3.5, live.get(0).worldZ());
        assertEquals(1, live.get(0).intensityLevel());
    }

    @Test
    @DisplayName("a sequence lives exactly the style's total lifetime for its kind, then is gone")
    void aSequenceLivesItsStyledLifetime() {
        ImpactEffects effects = new ImpactEffects(8);
        effects.accept(1L, ImpactPresentationKind.MISS, -1, 0, 0, 0, 100L);
        long lifetime = (long) Math.ceil(ImpactEffectStyle.totalLifetimeTicks(ImpactPresentationKind.MISS));

        assertEquals(1, effects.activeCount(100L + lifetime - 1));
        assertEquals(0, effects.activeCount(100L + lifetime));
    }

    @Test
    @DisplayName("IMPACT and MISS never share a slot: each is its own sequence with its own kind")
    void impactAndMissAreDistinctSequences() {
        ImpactEffects effects = new ImpactEffects(8);

        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, 0, 0, 0, 0L);
        effects.accept(2L, ImpactPresentationKind.MISS, -1, 0, 0, 0, 0L);

        List<ImpactEffects.Sequence> live = effects.sequences(0L);
        assertEquals(2, live.size());
        assertTrue(live.stream().anyMatch(s -> s.kind() == ImpactPresentationKind.IMPACT));
        assertTrue(live.stream().anyMatch(s -> s.kind() == ImpactPresentationKind.MISS));
    }

    @Test
    @DisplayName("two impacts of the same kind landing close together within the coalesce window "
            + "produce one intensified sequence, not a stack")
    void coalescingImpactsProduceOneIntensifiedSequence() {
        ImpactEffects effects = new ImpactEffects(8);

        effects.accept(1L, ImpactPresentationKind.IMPACT, MunitionKind.MISSILE.ordinal(), 10.0, 10.0, 10.0, 0L);
        effects.accept(2L, ImpactPresentationKind.IMPACT, MunitionKind.MISSILE.ordinal(),
                10.0 + ImpactEffectStyle.COALESCE_RADIUS_METRES * 0.5, 10.0, 10.0,
                ImpactEffectStyle.COALESCE_WINDOW_TICKS);

        List<ImpactEffects.Sequence> live = effects.sequences(ImpactEffectStyle.COALESCE_WINDOW_TICKS);
        assertEquals(1, live.size(), "a salvo on one spot must not stack effects");
        assertEquals(2, live.get(0).intensityLevel());
        assertEquals(0L, live.get(0).startTick(),
                "coalescing must not restart the sequence's own clock, or a fast salvo would strobe");
    }

    @Test
    @DisplayName("a coalescing hit moves the sequence's anchor to the newest hit's position")
    void coalescingMovesTheAnchor() {
        ImpactEffects effects = new ImpactEffects(8);
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, 0.0, 0.0, 0.0, 0L);

        effects.accept(2L, ImpactPresentationKind.IMPACT, -1, 1.0, 0.0, 0.0, 1L);

        ImpactEffects.Sequence sequence = effects.sequences(1L).get(0);
        assertEquals(1.0, sequence.worldX());
    }

    @Test
    @DisplayName("a coalescing torpedo hit makes a running missile-scaled sequence use the stronger scale")
    void coalescingUsesTheStrongerWarheadScale() {
        ImpactEffects effects = new ImpactEffects(8);
        effects.accept(1L, ImpactPresentationKind.IMPACT, MunitionKind.MISSILE.ordinal(), 0.0, 0.0, 0.0, 0L);

        effects.accept(2L, ImpactPresentationKind.IMPACT, MunitionKind.TORPEDO.ordinal(), 0.5, 0.0, 0.0, 1L);

        double scale = effects.sequences(1L).get(0).warheadScale();
        assertEquals(ImpactEffectStyle.warheadScale(MunitionKind.TORPEDO), scale, 1e-9);
    }

    @Test
    @DisplayName("impacts far apart never coalesce: each is its own sequence")
    void distantImpactsDoNotCoalesce() {
        ImpactEffects effects = new ImpactEffects(8);
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, 0.0, 0.0, 0.0, 0L);

        effects.accept(2L, ImpactPresentationKind.IMPACT, -1,
                ImpactEffectStyle.COALESCE_RADIUS_METRES * 10.0, 0.0, 0.0, 0L);

        assertEquals(2, effects.sequences(0L).size());
    }

    @Test
    @DisplayName("impacts on the same spot outside the coalesce window never coalesce")
    void impactsOutsideTheWindowDoNotCoalesce() {
        ImpactEffects effects = new ImpactEffects(8);
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, 0.0, 0.0, 0.0, 0L);

        effects.accept(2L, ImpactPresentationKind.IMPACT, -1, 0.0, 0.0, 0.0,
                ImpactEffectStyle.COALESCE_WINDOW_TICKS + 1);

        assertEquals(2, effects.sequences(ImpactEffectStyle.COALESCE_WINDOW_TICKS + 1).size());
    }

    @Test
    @DisplayName("an IMPACT and a MISS landing on the same spot never coalesce with each other")
    void impactAndMissNeverCoalesceTogether() {
        ImpactEffects effects = new ImpactEffects(8);
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, 0.0, 0.0, 0.0, 0L);

        effects.accept(2L, ImpactPresentationKind.MISS, -1, 0.0, 0.0, 0.0, 1L);

        assertEquals(2, effects.sequences(1L).size(),
                "a miss must never merge into, or be drawn as, a hull impact");
    }

    @Test
    @DisplayName("intensity from repeated coalescing is capped at the style's maximum")
    void intensityIsCapped() {
        ImpactEffects effects = new ImpactEffects(64);
        for (long round = 0; round < ImpactEffectStyle.MAX_INTENSITY_LEVEL + 10L; round++) {
            effects.accept(round, ImpactPresentationKind.IMPACT, -1, 0.0, 0.0, 0.0, round);
        }

        assertEquals(1, effects.sequences(0L).size());
        assertEquals(ImpactEffectStyle.MAX_INTENSITY_LEVEL, effects.sequences(0L).get(0).intensityLevel());
    }

    @Test
    @DisplayName("a round reported twice produces one sequence: a duplicate delivery is dropped")
    void aDuplicateDeliveryIsDropped() {
        ImpactEffects effects = new ImpactEffects(8);

        assertTrue(effects.accept(9L, ImpactPresentationKind.IMPACT, -1, 0, 0, 0, 0L));
        assertFalse(effects.accept(9L, ImpactPresentationKind.IMPACT, -1, 0, 0, 0, 0L),
                "a server never legitimately reports the same round's terminal event twice, "
                        + "but a network layer can redeliver one");

        assertEquals(1, effects.activeCount(0L));
    }

    @Test
    @DisplayName("past the cap the oldest sequence is dropped, never queued")
    void pastTheCapTheOldestIsDroppedNeverQueued() {
        ImpactEffects effects = new ImpactEffects(3);

        for (long id = 0; id < 5; id++) {
            effects.accept(id, ImpactPresentationKind.IMPACT, -1, id, 0, 0,
                    id * (ImpactEffectStyle.COALESCE_WINDOW_TICKS + 1));
        }

        List<ImpactEffects.Sequence> live =
                effects.sequences(4 * (ImpactEffectStyle.COALESCE_WINDOW_TICKS + 1));
        assertEquals(3, live.size());
        assertEquals(2L, live.get(0).projectileVisualId());
        assertEquals(4L, live.get(2).projectileVisualId());
    }

    @Test
    @DisplayName("twenty simultaneous impacts across the whole engagement stay inside the shipped cap")
    void twentySimultaneousImpactsStayInsideTheCap() {
        ImpactEffects effects = new ImpactEffects();

        for (long round = 0; round < 20; round++) {
            effects.accept(round, ImpactPresentationKind.IMPACT, -1,
                    round * ImpactEffectStyle.COALESCE_RADIUS_METRES * 10.0, 0, 0, 0L);
        }

        assertTrue(effects.activeCount(0L) <= ImpactEffectStyle.MAX_ACTIVE_SEQUENCES);
    }

    @Test
    @DisplayName("the shipped default cap is the style's own")
    void theDefaultCapIsTheStyles() {
        ImpactEffects effects = new ImpactEffects();

        for (long round = 0; round < ImpactEffectStyle.MAX_ACTIVE_SEQUENCES * 3L; round++) {
            effects.accept(round, ImpactPresentationKind.IMPACT, -1,
                    round * ImpactEffectStyle.COALESCE_RADIUS_METRES * 10.0, 0, 0, 0L);
        }

        assertEquals(ImpactEffectStyle.MAX_ACTIVE_SEQUENCES, effects.activeCount(0L));
    }

    @Test
    @DisplayName("a non-finite position is refused and stores nothing")
    void aNonFinitePositionIsRefused() {
        ImpactEffects effects = new ImpactEffects(8);

        assertFalse(effects.accept(1L, ImpactPresentationKind.IMPACT, -1, Double.NaN, 0, 0, 0L));
        assertFalse(effects.accept(2L, ImpactPresentationKind.IMPACT, -1, 0, Double.POSITIVE_INFINITY, 0, 0L));
        assertFalse(effects.accept(3L, ImpactPresentationKind.IMPACT, -1, 0, 0, Double.NEGATIVE_INFINITY, 0L));

        assertEquals(0, effects.activeCount(0L));
    }

    @Test
    @DisplayName("clear drops every sequence and every remembered round, for a disconnect")
    void clearDropsEverything() {
        ImpactEffects effects = new ImpactEffects(8);
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, 0, 0, 0, 0L);

        effects.clear();

        assertEquals(0, effects.activeCount(0L));
        // Clearing forgets the round too: the same id may legitimately produce a new sequence
        // after a reconnect, exactly like InterceptFlashEffects.clear.
        assertTrue(effects.accept(1L, ImpactPresentationKind.IMPACT, -1, 0, 0, 0, 0L));
    }

    @Test
    @DisplayName("a non-positive cap is refused")
    void nonPositiveCapIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ImpactEffects(0));
        assertThrows(IllegalArgumentException.class, () -> new ImpactEffects(-1));
    }

    @Test
    @DisplayName("a null presentation kind is refused")
    void nullKindIsRefused() {
        ImpactEffects effects = new ImpactEffects(8);
        assertThrows(NullPointerException.class,
                () -> effects.accept(1L, null, -1, 0, 0, 0, 0L));
    }
}
