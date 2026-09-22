package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ImpactEffectStyleTest {

    @Test
    @DisplayName("IMPACT draws every layer; MISS skips the spark burst and the explosion ring")
    void missSkipsSparkAndExplosion() {
        assertFalse(ImpactEffectStyle.sparkWindow(ImpactPresentationKind.IMPACT).isEmpty());
        assertFalse(ImpactEffectStyle.explosionWindow(ImpactPresentationKind.IMPACT).isEmpty());

        assertTrue(ImpactEffectStyle.sparkWindow(ImpactPresentationKind.MISS).isEmpty());
        assertTrue(ImpactEffectStyle.explosionWindow(ImpactPresentationKind.MISS).isEmpty());
        // A miss still flashes, dimly, and still leaves a brief residue puff.
        assertFalse(ImpactEffectStyle.flashWindow(ImpactPresentationKind.MISS).isEmpty());
        assertFalse(ImpactEffectStyle.residueWindow(ImpactPresentationKind.MISS).isEmpty());
    }

    @Test
    @DisplayName("the four layers are staggered: flash first, then sparks, then explosion, then residue")
    void layersAreStaggered() {
        ImpactPhaseWindow flash = ImpactEffectStyle.flashWindow(ImpactPresentationKind.IMPACT);
        ImpactPhaseWindow spark = ImpactEffectStyle.sparkWindow(ImpactPresentationKind.IMPACT);
        ImpactPhaseWindow explosion = ImpactEffectStyle.explosionWindow(ImpactPresentationKind.IMPACT);
        ImpactPhaseWindow residue = ImpactEffectStyle.residueWindow(ImpactPresentationKind.IMPACT);

        assertEquals(0.0, flash.startTicks());
        assertTrue(spark.startTicks() >= flash.startTicks());
        assertTrue(explosion.startTicks() >= spark.startTicks());
        assertTrue(residue.startTicks() >= flash.endTicks(),
                "residue is brief and trails the flash, not simultaneous with it");
        assertTrue(residue.endTicks() >= explosion.endTicks() - 1.0,
                "residue should still be visible as, or shortly after, the explosion fades");
    }

    @Test
    @DisplayName("total lifetime is the latest of the four layers' own ends")
    void totalLifetimeIsTheLatestEnd() {
        double expected = Math.max(
                Math.max(
                        ImpactEffectStyle.flashWindow(ImpactPresentationKind.IMPACT).endTicks(),
                        ImpactEffectStyle.sparkWindow(ImpactPresentationKind.IMPACT).endTicks()),
                Math.max(
                        ImpactEffectStyle.explosionWindow(ImpactPresentationKind.IMPACT).endTicks(),
                        ImpactEffectStyle.residueWindow(ImpactPresentationKind.IMPACT).endTicks()));

        assertEquals(expected, ImpactEffectStyle.totalLifetimeTicks(ImpactPresentationKind.IMPACT), 1e-9);
    }

    @Test
    @DisplayName("a miss's total lifetime is strictly shorter than a hull impact's")
    void missIsShorterThanImpact() {
        assertTrue(
                ImpactEffectStyle.totalLifetimeTicks(ImpactPresentationKind.MISS)
                        < ImpactEffectStyle.totalLifetimeTicks(ImpactPresentationKind.IMPACT));
    }

    @Test
    @DisplayName("a miss and an impact never share a residue colour or a flash glow colour")
    void missAndImpactColoursDiffer() {
        assertTrue(
                ImpactEffectStyle.residueColorArgb(ImpactPresentationKind.IMPACT)
                        != ImpactEffectStyle.residueColorArgb(ImpactPresentationKind.MISS));
        assertTrue(
                ImpactEffectStyle.flashGlowColorArgb(ImpactPresentationKind.IMPACT)
                        != ImpactEffectStyle.flashGlowColorArgb(ImpactPresentationKind.MISS));
    }

    @Test
    @DisplayName("a torpedo's warhead scale is larger than a missile's, and a missile's is the 1.0 baseline")
    void torpedoScalesLargerThanMissile() {
        assertEquals(1.0, ImpactEffectStyle.warheadScale(MunitionKind.MISSILE), 1e-9);
        assertTrue(ImpactEffectStyle.warheadScale(MunitionKind.TORPEDO) > 1.0);
    }

    @Test
    @DisplayName("an unrecognised or unknown munition ordinal scales as the smaller, conservative family")
    void unknownOrdinalScalesConservatively() {
        double missileScale = ImpactEffectStyle.warheadScale(MunitionVisualStyle.DEFAULT_KIND);

        assertEquals(missileScale, ImpactEffectStyle.warheadScaleForOrdinal(-1), 1e-9);
        assertEquals(missileScale, ImpactEffectStyle.warheadScaleForOrdinal(999), 1e-9);
        assertEquals(
                ImpactEffectStyle.warheadScale(MunitionKind.TORPEDO),
                ImpactEffectStyle.warheadScaleForOrdinal(MunitionKind.TORPEDO.ordinal()), 1e-9);
    }

    @Test
    @DisplayName("intensity scale is 1.0 at level 1, grows with each level, and caps at MAX_INTENSITY_LEVEL")
    void intensityScaleGrowsAndCaps() {
        assertEquals(1.0, ImpactEffectStyle.intensityScale(1), 1e-9);
        assertTrue(ImpactEffectStyle.intensityScale(2) > ImpactEffectStyle.intensityScale(1));
        assertEquals(
                ImpactEffectStyle.intensityScale(ImpactEffectStyle.MAX_INTENSITY_LEVEL),
                ImpactEffectStyle.intensityScale(ImpactEffectStyle.MAX_INTENSITY_LEVEL + 50), 1e-9);
    }

    @Test
    @DisplayName("an intensity level below 1 is refused")
    void nonPositiveIntensityIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> ImpactEffectStyle.intensityScale(0));
    }

    @Test
    @DisplayName("the derived per-frame quad cap is the product of the two stated inputs")
    void quadCapIsDerived() {
        assertEquals(
                ImpactEffectStyle.MAX_ACTIVE_SEQUENCES * ImpactEffectStyle.QUADS_PER_SEQUENCE,
                ImpactEffectStyle.MAX_QUADS_PER_FRAME);
    }
}
