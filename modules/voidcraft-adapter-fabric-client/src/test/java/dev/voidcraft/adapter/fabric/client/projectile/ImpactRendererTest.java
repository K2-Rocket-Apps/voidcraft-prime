package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.projectile.ImpactEffects;
import dev.voidcraft.model.projectile.ImpactEffectStyle;
import dev.voidcraft.model.projectile.ImpactPresentationKind;
import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What one frame draws for the impact-effect store, decided with no graphics pipeline running —
 * mirroring {@code TorpedoTrailRendererTest}'s shape.
 */
class ImpactRendererTest {

    private static final Vector3d CAMERA = new Vector3d(0.0, 64.0, 0.0);

    private static List<ImpactRenderer.Prepared> prepared(ImpactEffects effects, long tick, double partialTick) {
        List<ImpactRenderer.Prepared> out = new ArrayList<>();
        ImpactRenderer.prepare(effects, tick, partialTick, CAMERA, out);
        return out;
    }

    @Test
    @DisplayName("at the very first instant, only the flash layer draws: two quads, core and glow")
    void atTheFirstInstantOnlyTheFlashDraws() {
        ImpactEffects effects = new ImpactEffects();
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, CAMERA.x + 5.0, CAMERA.y, CAMERA.z, 0L);

        assertEquals(2, prepared(effects, 0L, 0.0).size());
    }

    @Test
    @DisplayName("while sparks and the explosion overlap, both layers draw and the flash no longer does")
    void sparksAndExplosionOverlapWhileFlashHasEnded() {
        ImpactEffects effects = new ImpactEffects();
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, CAMERA.x + 5.0, CAMERA.y, CAMERA.z, 0L);

        // Flash ends at tick 2; spark [1, 8) and explosion [2, 18) are both live at tick 3.
        int quads = prepared(effects, 3L, 0.0).size();

        assertEquals(ImpactEffectStyle.SPARK_COUNT + 2, quads,
                "8 spark quads plus the explosion's core and outer layer");
    }

    @Test
    void combatBudgetReducesDecorativeSparksButKeepsEveryExplosion() {
        ImpactEffects effects = new ImpactEffects();
        for (int i = 0; i < 3; i++) {
            effects.accept(i, ImpactPresentationKind.IMPACT, -1, CAMERA.x + 5 + i * 4, CAMERA.y, CAMERA.z, 0L);
        }
        List<ImpactRenderer.Prepared> out = new ArrayList<>();
        ImpactRenderer.prepare(effects, 3L, 0.0, CAMERA, out, 1);
        assertEquals(3 * 2 + ImpactEffectStyle.SPARK_COUNT, out.size());
    }

    @Test
    void missDoesNotConsumeTheImpactSparkBudget() {
        ImpactEffects effects = new ImpactEffects();
        effects.accept(1L, ImpactPresentationKind.MISS, -1, CAMERA.x + 5, CAMERA.y, CAMERA.z, 0L);
        effects.accept(2L, ImpactPresentationKind.IMPACT, -1, CAMERA.x + 10, CAMERA.y, CAMERA.z, 0L);
        List<ImpactRenderer.Prepared> out = new ArrayList<>();
        ImpactRenderer.prepare(effects, 3L, 0.0, CAMERA, out, 1);
        assertEquals(1 + 2 + ImpactEffectStyle.SPARK_COUNT, out.size());
    }

    @Test
    @DisplayName("a MISS never draws a spark burst or an explosion ring, only its flash and its residue")
    void aMissNeverDrawsSparksOrExplosion() {
        ImpactEffects effects = new ImpactEffects();
        effects.accept(1L, ImpactPresentationKind.MISS, -1, CAMERA.x + 5.0, CAMERA.y, CAMERA.z, 0L);

        // At tick 5 a MISS's flash [0, 2) has ended and its residue [2, 8) is live.
        assertEquals(1, prepared(effects, 5L, 0.0).size(), "residue alone: one quad");
    }

    @Test
    @DisplayName("a sequence past the interest radius draws nothing, whatever phase it is in")
    void aSequencePastTheDrawRangeDrawsNothing() {
        ImpactEffects effects = new ImpactEffects();
        double farAway = CAMERA.x + ImpactEffectStyle.MAX_DRAW_RANGE_METRES * 2.0;
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, farAway, CAMERA.y, CAMERA.z, 0L);

        assertTrue(prepared(effects, 0L, 0.0).isEmpty());
    }

    @Test
    @DisplayName("past the reduced-detail threshold, the spark burst is skipped but the explosion still draws")
    void reducedDetailSkipsSparksOnly() {
        ImpactEffects effects = new ImpactEffects();
        double reduced = CAMERA.x + ImpactEffectStyle.REDUCED_BEYOND_METRES + 1.0;
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, reduced, CAMERA.y, CAMERA.z, 0L);

        int quads = prepared(effects, 3L, 0.0).size();

        assertEquals(2, quads, "only the explosion's core and outer layer; no spark quads");
    }

    @Test
    @DisplayName("a sequence whose lifetime has fully elapsed draws nothing")
    void anExpiredSequenceDrawsNothing() {
        ImpactEffects effects = new ImpactEffects();
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, CAMERA.x + 5.0, CAMERA.y, CAMERA.z, 0L);
        long lifetime = (long) Math.ceil(ImpactEffectStyle.totalLifetimeTicks(ImpactPresentationKind.IMPACT));

        assertTrue(prepared(effects, lifetime, 0.0).isEmpty());
    }

    @Test
    @DisplayName("the saturated cap of simultaneous sequences still stays inside the stated per-frame quad budget")
    void saturatedSequencesStayInsideTheQuadBudget() {
        ImpactEffects effects = new ImpactEffects();
        // Spaced past the coalesce radius (so every round keeps its own sequence) but well inside
        // the full-detail threshold (so every sequence draws at FULL, sparks included) — the
        // genuine worst case, rather than one this test's own spacing would already thin out.
        double spacingMetres = ImpactEffectStyle.COALESCE_RADIUS_METRES + 0.5;
        for (long round = 0; round < ImpactEffectStyle.MAX_ACTIVE_SEQUENCES; round++) {
            effects.accept(round, ImpactPresentationKind.IMPACT, -1,
                    CAMERA.x + round * spacingMetres, CAMERA.y, CAMERA.z, 0L);
        }
        assertTrue(
                (ImpactEffectStyle.MAX_ACTIVE_SEQUENCES - 1) * spacingMetres < ImpactEffectStyle.REDUCED_BEYOND_METRES,
                "this case must keep every sequence at FULL detail, or it proves nothing");
        assertEquals(ImpactEffectStyle.MAX_ACTIVE_SEQUENCES, effects.activeCount(0L),
                "this case must actually saturate the store, or it proves nothing");

        // Elapsed tick 1: flash [0, 2) and spark [1, 8) overlap for every sequence, the heaviest
        // simultaneous combination this presentation ever draws.
        int quads = prepared(effects, 1L, 0.0).size();

        assertEquals(
                ImpactEffectStyle.MAX_ACTIVE_SEQUENCES * (2 + ImpactEffectStyle.SPARK_COUNT), quads);
        assertTrue(quads <= ImpactRenderer.MAX_QUADS_PER_FRAME,
                "the store's own cap is what bounds the frame, whatever the engagement size was");
    }

    @Test
    @DisplayName("preparing a frame clears whatever the last frame left, so nothing is drawn twice")
    void preparingReusesTheCallersList() {
        ImpactEffects effects = new ImpactEffects();
        effects.accept(1L, ImpactPresentationKind.IMPACT, -1, CAMERA.x + 5.0, CAMERA.y, CAMERA.z, 0L);
        List<ImpactRenderer.Prepared> out = new ArrayList<>();

        ImpactRenderer.prepare(effects, 0L, 0.0, CAMERA, out);
        ImpactRenderer.prepare(effects, 0L, 0.0, CAMERA, out);

        assertEquals(2, out.size());
    }
}
