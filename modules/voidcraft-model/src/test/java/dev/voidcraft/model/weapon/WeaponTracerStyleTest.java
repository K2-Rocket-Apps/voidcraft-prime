package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeaponTracerStyleTest {

    @Test
    @DisplayName("every weapon kind has a style, so a renderer never has to invent one")
    void everyKindHasAStyle() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertEquals(kind, style.kind());
        }
    }

    @Test
    @DisplayName("the core is narrower than the glow it sits inside, for both kinds")
    void coreIsNarrowerThanGlow() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertTrue(
                    style.coreHalfWidthMetres() < style.glowHalfWidthMetres(),
                    kind + " core must sit inside its glow");
        }
    }

    @Test
    @DisplayName("a spinal discharge is heavier than a turret discharge on every axis that reads")
    void spinalIsHeavierThanBeamOnEveryAxis() {
        WeaponTracerStyle beam = WeaponTracerStyle.forKind(WeaponKind.BEAM);
        WeaponTracerStyle spinal = WeaponTracerStyle.forKind(WeaponKind.SPINAL);

        assertTrue(spinal.coreHalfWidthMetres() > beam.coreHalfWidthMetres(), "heavier core");
        assertTrue(spinal.glowHalfWidthMetres() > beam.glowHalfWidthMetres(), "wider glow");
        assertTrue(
                spinal.muzzleFlashHalfSizeMetres() > beam.muzzleFlashHalfSizeMetres(),
                "stronger muzzle flash");
        assertTrue(
                spinal.impactFlashHalfSizeMetres() > beam.impactFlashHalfSizeMetres(),
                "stronger impact flash");
        assertTrue(spinal.lifetimeTicks() > beam.lifetimeTicks(), "longer lifetime");
        assertTrue(spinal.impactSparkCount() > beam.impactSparkCount(), "denser spark burst");
        assertTrue(
                spinal.lodCoreOnlyMetres() > beam.lodCoreOnlyMetres(),
                "a heavier discharge keeps its glow further out");
    }

    @Test
    @DisplayName("the flashes are shorter-lived than the beam they belong to")
    void flashesAreShorterLivedThanTheBeam() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertTrue(
                    style.flashLifetimeTicks() < style.lifetimeTicks(),
                    kind + " flash must expire before its beam does");
        }
    }

    @Test
    @DisplayName("the core reads as hot white and the glow carries the kind's colour")
    void coreIsWhiterThanTheGlow() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertTrue(
                    saturation(style.coreColorArgb()) < saturation(style.glowColorArgb()),
                    kind + " core must be closer to white than its glow");
            assertEquals(0xFF, (style.coreColorArgb() >>> 24) & 0xFF, "core is fully opaque");
            assertEquals(0xFF, (style.glowColorArgb() >>> 24) & 0xFF, "glow is fully opaque");
        }
    }

    @Test
    @DisplayName("the glow is drawn under the core, so the glow alpha is the lower of the two")
    void glowAlphaScaleIsBelowTheCoreAlphaScale() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertTrue(
                    style.glowAlphaScale() < style.coreAlphaScale(),
                    kind + " glow must be the dimmer layer");
            assertTrue(style.glowAlphaScale() > 0.0, "the glow must still be visible");
            assertTrue(style.coreAlphaScale() <= 1.0, "the core may not exceed full opacity");
        }
    }

    @Test
    @DisplayName("every style culls no further out than the broadcast interest radius")
    void lodThresholdStaysInsideTheInterestRadius() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertTrue(
                    style.lodCoreOnlyMetres() < WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES,
                    kind + " must degrade before the server stops telling anyone about the shot");
        }
    }

    @Test
    @DisplayName("the live-tracer cap times the per-tracer quad count stays inside the quad budget")
    void theCapStaysInsideTheQuadBudget() {
        assertTrue(
                WeaponTracerStyle.MAX_ACTIVE_TRACERS * WeaponTracerStyle.QUADS_PER_TRACER
                        <= WeaponTracerStyle.MAX_QUADS_PER_FRAME,
                "layering must lower the tracer cap rather than raise the per-frame ceiling");
    }

    @Test
    @DisplayName("a style with a core wider than its glow is refused")
    void coreWiderThanGlowIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerStyle(
                WeaponKind.BEAM, 0.20, 0.10, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 48.0, 6));
    }

    @Test
    @DisplayName("a flash that outlives its beam is refused")
    void flashOutlivingTheBeamIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 6L, 6L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 48.0, 6));
    }

    @Test
    @DisplayName("non-positive sizes, lifetimes, and thresholds are refused")
    void nonPositiveBoundsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerStyle(
                WeaponKind.BEAM, 0.0, 0.09, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 48.0, 6));
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 0L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 48.0, 6));
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 0.0, 6));
    }

    @Test
    @DisplayName("a negative spark count is refused; zero is allowed as a deliberate no-burst kind")
    void sparkCountBoundsAreEnforced() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 48.0, -1));
        assertEquals(0, new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 48.0, 0).impactSparkCount());
    }

    @Test
    @DisplayName("an alpha scale outside (0, 1] is refused")
    void alphaScaleBoundsAreEnforced() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.5, 0.45, 48.0, 6));
        assertThrows(IllegalArgumentException.class, () -> new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.0, 48.0, 6));
    }

    @Test
    @DisplayName("no spark burst may exceed the per-impact cap the budget enforces")
    void styleSparkCountsFitThePerImpactCap() {
        for (WeaponKind kind : WeaponKind.values()) {
            assertTrue(
                    WeaponTracerStyle.forKind(kind).impactSparkCount()
                            <= WeaponTracerStyle.MAX_SPARKS_PER_IMPACT,
                    kind + " burst must fit the per-impact cap");
        }
    }

    @Test
    @DisplayName("a known wire ordinal resolves to that kind's own style")
    void knownOrdinalResolvesToItsKind() {
        for (WeaponKind kind : WeaponKind.values()) {
            assertEquals(
                    WeaponTracerStyle.forKind(kind),
                    WeaponTracerStyle.forOrdinal(kind.ordinal()));
        }
    }

    @Test
    @DisplayName("an ordinal this build has never heard of falls back to the turret style")
    void unknownOrdinalFallsBackToTheTurretStyle() {
        WeaponTracerStyle beam = WeaponTracerStyle.forKind(WeaponKind.BEAM);

        assertEquals(beam, WeaponTracerStyle.forOrdinal(-1));
        assertEquals(beam, WeaponTracerStyle.forOrdinal(WeaponKind.values().length));
        assertEquals(beam, WeaponTracerStyle.forOrdinal(Integer.MAX_VALUE));
        assertEquals(beam, WeaponTracerStyle.forOrdinal(Integer.MIN_VALUE));
    }

    @Test
    @DisplayName("forKind refuses a null kind rather than guessing one")
    void forKindRefusesNull() {
        assertThrows(NullPointerException.class, () -> WeaponTracerStyle.forKind(null));
    }

    /** How far a packed ARGB colour is from grey, ignoring alpha: 0 for white, higher for hue. */
    private static int saturation(int argb) {
        int red = (argb >> 16) & 0xFF;
        int green = (argb >> 8) & 0xFF;
        int blue = argb & 0xFF;
        return Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue));
    }
}
