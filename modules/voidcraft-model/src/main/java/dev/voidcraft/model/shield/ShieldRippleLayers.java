package dev.voidcraft.model.shield;

/**
 * The two layers Issue #150 adds around a ripple's band: a bright impact core at the anchor and a
 * faint residual glow over the struck region that outlives the band.
 *
 * <p>Ship-local and engine-agnostic like {@link ShieldRippleSpec}, which carries one of these. The
 * band itself — the expanding wavefront — stays on the spec's own {@code radiusMetres} and
 * {@code intensity}, so a renderer that only ever drew the band keeps working, and the layers are
 * additions rather than a re-definition.
 *
 * <p>Every radius is a model-metre radius on the struck face and is held to the same face cap as
 * the band; {@link ShieldRippleSpec}'s constructor enforces that against its anchor. A layer at
 * intensity zero is legal and means "not drawn this frame" — the residual-glow phase after the
 * band has faded is a spec whose band and core are both at zero — and a renderer must skip such a
 * layer rather than draw it at the palette's alpha floor.
 *
 * @param coreRadiusMetres half-size of the impact core, positive
 * @param coreIntensity how strongly to draw the core, {@code [0, 1]}, already damped by the
 *     viewer's accessibility settings
 * @param coreColorArgb the packed core colour presentation chose
 * @param glowRadiusMetres half-size of the residual glow, positive
 * @param glowIntensity how strongly to draw the glow, {@code [0, 1]}, already damped
 * @param glowColorArgb the packed glow colour presentation chose
 */
public record ShieldRippleLayers(
        double coreRadiusMetres,
        double coreIntensity,
        int coreColorArgb,
        double glowRadiusMetres,
        double glowIntensity,
        int glowColorArgb) {

    public ShieldRippleLayers {
        requirePositiveRadius("core", coreRadiusMetres);
        requirePositiveRadius("glow", glowRadiusMetres);
        requireUnit("core", coreIntensity);
        requireUnit("glow", glowIntensity);
    }

    /**
     * Whether any layer here would draw.
     *
     * @return true when the core or the glow has a non-zero intensity
     */
    public boolean drawsAnything() {
        return coreIntensity > 0.0 || glowIntensity > 0.0;
    }

    private static void requirePositiveRadius(String layer, double radius) {
        if (!Double.isFinite(radius) || radius <= 0.0) {
            throw new IllegalArgumentException(
                    layer + " radius must be finite and positive, got " + radius);
        }
    }

    private static void requireUnit(String layer, double intensity) {
        if (!Double.isFinite(intensity) || intensity < 0.0 || intensity > 1.0) {
            throw new IllegalArgumentException(
                    layer + " intensity must be in [0, 1], got " + intensity);
        }
    }
}
