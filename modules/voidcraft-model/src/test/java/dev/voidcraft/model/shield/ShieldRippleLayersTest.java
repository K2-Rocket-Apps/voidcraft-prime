package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The layered ripple value's own guarantees: every layer stays inside the face cap, every
 * intensity stays a unit scalar, and a spec that carries no layers at all is refused.
 */
class ShieldRippleLayersTest {

    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();

    private static ShieldSurfaceAnchor anchor() {
        ShieldFieldGeometry box = new ShieldFieldGeometry(
                new ModelPoint(100.0, 60.0, -100.0),
                new ModelVector(10.0, 6.0, 14.0),
                1.0e-6,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
        return ShieldImpactSurface.faceCentre(box, ShieldRegion.PORT, TUNING);
    }

    private static ShieldRippleLayers layers(double core, double glow) {
        return new ShieldRippleLayers(core, 0.8, 0xFFFFFFFF, glow, 0.3, 0xFF4FC3F7);
    }

    @Test
    @DisplayName("a spec carries its layers and the band radius stays the leading edge")
    void specCarriesLayers() {
        ShieldSurfaceAnchor at = anchor();
        double cap = at.rippleRadiusCapMetres();
        ShieldRippleSpec spec = new ShieldRippleSpec(
                ShieldRegion.PORT, at, cap * 0.8, 0.9, false, 0xFF4FC3F7, 400,
                layers(cap * 0.2, cap * 0.8));
        assertEquals(cap * 0.2, spec.layers().coreRadiusMetres());
        assertEquals(cap * 0.8, spec.layers().glowRadiusMetres());
        assertEquals(0.8, spec.layers().coreIntensity());
        assertEquals(0.3, spec.layers().glowIntensity());
    }

    @Test
    @DisplayName("no layer may reach past the face cap the band itself is held to")
    void layersStayInsideTheCap() {
        ShieldSurfaceAnchor at = anchor();
        double cap = at.rippleRadiusCapMetres();
        assertThrows(IllegalArgumentException.class, () -> new ShieldRippleSpec(
                ShieldRegion.PORT, at, cap * 0.8, 0.9, false, 0xFF4FC3F7, 400,
                layers(cap * 1.01, cap * 0.8)));
        assertThrows(IllegalArgumentException.class, () -> new ShieldRippleSpec(
                ShieldRegion.PORT, at, cap * 0.8, 0.9, false, 0xFF4FC3F7, 400,
                layers(cap * 0.2, cap * 1.01)));
    }

    @Test
    @DisplayName("layer radii are positive and intensities are unit scalars, or the value is refused")
    void layerValuesAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> layers(0.0, 1.0));
        assertThrows(IllegalArgumentException.class, () -> layers(1.0, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> new ShieldRippleLayers(1.0, 1.01, 0, 1.0, 0.5, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new ShieldRippleLayers(1.0, 0.5, 0, 1.0, -0.01, 0));
    }

    @Test
    @DisplayName("a band at zero intensity is a legal residual-glow phase, not an error")
    void zeroBandIntensityIsTheGlowPhase() {
        ShieldSurfaceAnchor at = anchor();
        double cap = at.rippleRadiusCapMetres();
        ShieldRippleSpec spec = new ShieldRippleSpec(
                ShieldRegion.PORT, at, cap * 0.8, 0.0, false, 0x184FC3F7, 1000,
                new ShieldRippleLayers(cap * 0.2, 0.0, 0, cap * 0.8, 0.2, 0xFF4FC3F7));
        assertEquals(0.0, spec.intensity());
        assertEquals(0.2, spec.layers().glowIntensity());
    }

    @Test
    @DisplayName("a lit band with both layers dark is legal: the layers are additions, not requirements")
    void bandOnlyIsLegal() {
        ShieldSurfaceAnchor at = anchor();
        double cap = at.rippleRadiusCapMetres();
        ShieldRippleSpec spec = new ShieldRippleSpec(
                ShieldRegion.PORT, at, cap * 0.5, 0.4, false, 0x804FC3F7, 300,
                new ShieldRippleLayers(cap * 0.2, 0.0, 0, cap * 0.8, 0.0, 0));
        assertEquals(0.4, spec.intensity());
        assertEquals(false, spec.layers().drawsAnything());
    }

    @Test
    @DisplayName("a spec with every layer dark is refused: nothing to draw is not a drawable value")
    void allDarkIsRefused() {
        ShieldSurfaceAnchor at = anchor();
        double cap = at.rippleRadiusCapMetres();
        assertThrows(IllegalArgumentException.class, () -> new ShieldRippleSpec(
                ShieldRegion.PORT, at, cap * 0.8, 0.0, false, 0x184FC3F7, 1000,
                new ShieldRippleLayers(cap * 0.2, 0.0, 0, cap * 0.8, 0.0, 0)));
    }

    @Test
    @DisplayName("layers are required")
    void layersAreRequired() {
        ShieldSurfaceAnchor at = anchor();
        assertThrows(NullPointerException.class, () -> new ShieldRippleSpec(
                ShieldRegion.PORT, at, 1.0, 0.5, false, 0xFF4FC3F7, 0, null));
    }
}
