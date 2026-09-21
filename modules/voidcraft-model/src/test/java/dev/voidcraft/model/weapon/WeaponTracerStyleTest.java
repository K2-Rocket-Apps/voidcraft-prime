package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeaponTracerStyleTest {

    /** Half widths the single-ribbon WeaponBeamRenderer drew before Issue #149 layered it. */
    private static final double LEGACY_BEAM_HALF_WIDTH = 0.06;
    private static final double LEGACY_SPINAL_HALF_WIDTH = 0.18;

    private static final WeaponTracerStyle BEAM = WeaponTracerStyle.forKind(WeaponKind.BEAM);
    private static final WeaponTracerStyle SPINAL = WeaponTracerStyle.forKind(WeaponKind.SPINAL);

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
    @DisplayName("a layered discharge is exactly the fill multiplier wider than the ribbon it replaced")
    void layeredWidthIsTheFillMultiplierOfThePreLayeringWidth() {
        // The pre-#149 WeaponBeamRenderer drew one ribbon at these half widths. The cap below is
        // derived from the assumption that layering multiplies that width by exactly
        // LAYERED_FILL_MULTIPLIER, so this is the assertion that keeps a style edit from quietly
        // widening the effect past the fill budget the cap was bought with.
        assertEquals(
                LEGACY_BEAM_HALF_WIDTH * WeaponTracerStyle.LAYERED_FILL_MULTIPLIER,
                BEAM.coreHalfWidthMetres() + BEAM.glowHalfWidthMetres(),
                1.0e-9);
        assertEquals(
                LEGACY_SPINAL_HALF_WIDTH * WeaponTracerStyle.LAYERED_FILL_MULTIPLIER,
                SPINAL.coreHalfWidthMetres() + SPINAL.glowHalfWidthMetres(),
                1.0e-9);
    }

    @Test
    @DisplayName("the far-field ribbon is exactly the pre-layering width, so distance costs no more")
    void farFieldRibbonIsThePreLayeringWidth() {
        assertEquals(LEGACY_BEAM_HALF_WIDTH, BEAM.distantHalfWidthMetres(), 1.0e-9);
        assertEquals(LEGACY_SPINAL_HALF_WIDTH, SPINAL.distantHalfWidthMetres(), 1.0e-9);
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertTrue(
                    style.distantHalfWidthMetres() > style.coreHalfWidthMetres(),
                    kind + " far-field ribbon must be wider than the bare core");
            assertTrue(
                    style.distantHalfWidthMetres() < style.glowHalfWidthMetres(),
                    kind + " far-field ribbon must be no wider than the full discharge");
        }
    }

    @Test
    @DisplayName("the far-field ribbon is the pre-layering beam in colour as well as in width")
    void farFieldRibbonKeepsTheKindsOwnColour() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertEquals(
                    style.glowColorArgb(), style.distantColorArgb(),
                    kind + " must keep the colour that says which mount fired at the one range "
                            + "where colour is all that is left of it");
            assertEquals(
                    style.coreAlphaScale(), style.distantAlphaScale(), 1.0e-9,
                    kind + " draws the far-field ribbon at full strength: it is the only layer "
                            + "left, so nothing else is adding to it");
        }
        assertNotEquals(
                BEAM.distantColorArgb(), SPINAL.distantColorArgb(),
                "a turret and a spinal that are told apart by colour up close must still be at "
                        + "range, which a shared near-white fallback would prevent");
    }

    @Test
    @DisplayName("every layer's colour is fully opaque, so an alpha scale is the only thing fading it")
    void everyLayerColourIsOpaque() {
        // Each layer's brightness is meant to be its alpha *scale* times its clock. The packed
        // alpha byte in the colour multiplies that, invisibly, and today every colour carries 0xFF
        // so the two agree. The far-field ribbon is where they could silently disagree: it takes
        // its scale from the core and its packed colour from the glow, so a glow colour that was
        // ever given a non-opaque byte would quietly stop it being the full-strength ribbon
        // distantAlphaScale() promises.
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertEquals(
                    0xFF, (style.coreColorArgb() >>> 24) & 0xFF, kind + " core colour must be opaque");
            assertEquals(
                    0xFF, (style.glowColorArgb() >>> 24) & 0xFF, kind + " glow colour must be opaque");
            assertEquals(
                    0xFF, (style.distantColorArgb() >>> 24) & 0xFF,
                    kind + " far-field colour must be opaque, or its alpha scale is not the whole "
                            + "story of how bright it is");
        }
    }

    @Test
    @DisplayName("the live-tracer cap is the pre-layering cap divided by the fill multiplier")
    void theCapIsDerivedFromThePreLayeringCap() {
        assertEquals(24, WeaponTracerStyle.PRE_LAYERING_TRACER_CAP, "the cap #149 inherited");
        assertEquals(12, WeaponTracerStyle.MAX_ACTIVE_TRACERS);
        assertEquals(
                WeaponTracerStyle.PRE_LAYERING_TRACER_CAP,
                WeaponTracerStyle.MAX_ACTIVE_TRACERS * WeaponTracerStyle.LAYERED_FILL_MULTIPLIER,
                "the division must be exact, or the cap is not the fill budget it claims to be");
        assertEquals(48, WeaponTracerStyle.MAX_QUADS_PER_FRAME);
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
