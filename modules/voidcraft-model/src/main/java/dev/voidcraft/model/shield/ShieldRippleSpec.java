package dev.voidcraft.model.shield;

import java.util.Objects;

/**
 * One localized shield ripple a client is currently drawing, entirely in the ship's own model
 * space.
 *
 * <p>This is the value that crosses from the engine-agnostic presentation layer
 * ({@code voidcraft-client}, which decides intensity, colour, and lifetime) to the renderer that
 * owns a real transform ({@code voidcraft-adapter-fabric-client}, which decides where that is in
 * the world this frame). Keeping it a plain model value is what lets both modules name it without
 * either one depending on the other, and what keeps the whole decision path unit-testable with no
 * game running.
 *
 * <p>It carries a radius, not a field. A ripple is a patch on one face of one region — there is
 * deliberately no representation here of a shell around the ship, because the simulation has six
 * independent regions and a whole-ship bubble would be a picture of a model this project does not
 * have.
 *
 * <p>Since Issue #150 the patch is layered: the band is the expanding wavefront this record has
 * always described, and {@link #layers()} adds the bright impact core at the anchor and the faint
 * residual glow that outlives the band. The band's own intensity may be zero — that is the
 * residual-glow phase — but a spec in which every layer is dark is refused, because a value with
 * nothing to draw is not a drawable value.
 *
 * @param region the authoritative region the server selected
 * @param anchor the face anchor the ripple is centred on, in model space
 * @param radiusMetres the current radius, positive and never above
 *     {@link ShieldSurfaceAnchor#rippleRadiusCapMetres()}
 * @param intensity how strongly to draw it, {@code [0, 1]}, already damped by the viewer's
 *     accessibility settings
 * @param collapse whether this effect represents a region collapse rather than an absorbed hit
 * @param colorArgb the packed colour presentation chose, already resolved against the viewer's
 *     colour-vision preference
 * @param agePermille how far through the band's lifetime the effect is, {@code 0..1000}, held at
 *     {@code 1000} through the residual-glow phase
 * @param layers the impact core and residual glow drawn with the band
 */
public record ShieldRippleSpec(
        ShieldRegion region,
        ShieldSurfaceAnchor anchor,
        double radiusMetres,
        double intensity,
        boolean collapse,
        int colorArgb,
        int agePermille,
        ShieldRippleLayers layers) {

    public ShieldRippleSpec {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(layers, "layers");
        if (anchor.region() != region) {
            throw new IllegalArgumentException(
                    "ripple for " + region + " carries an anchor on " + anchor.region());
        }
        if (!Double.isFinite(radiusMetres) || radiusMetres <= 0.0) {
            throw new IllegalArgumentException(
                    "ripple radius must be finite and positive, got " + radiusMetres);
        }
        if (radiusMetres > anchor.rippleRadiusCapMetres()) {
            throw new IllegalArgumentException(
                    "ripple radius " + radiusMetres + " exceeds this face's cap "
                            + anchor.rippleRadiusCapMetres());
        }
        if (!Double.isFinite(intensity) || intensity < 0.0 || intensity > 1.0) {
            throw new IllegalArgumentException(
                    "ripple intensity must be in [0, 1], got " + intensity);
        }
        if (agePermille < 0 || agePermille > 1000) {
            throw new IllegalArgumentException(
                    "ripple age must be 0..1000 permille, got " + agePermille);
        }
        if (layers.coreRadiusMetres() > anchor.rippleRadiusCapMetres()) {
            throw new IllegalArgumentException(
                    "core radius " + layers.coreRadiusMetres() + " exceeds this face's cap "
                            + anchor.rippleRadiusCapMetres());
        }
        if (layers.glowRadiusMetres() > anchor.rippleRadiusCapMetres()) {
            throw new IllegalArgumentException(
                    "glow radius " + layers.glowRadiusMetres() + " exceeds this face's cap "
                            + anchor.rippleRadiusCapMetres());
        }
        if (intensity <= 0.0 && !layers.drawsAnything()) {
            throw new IllegalArgumentException(
                    "a ripple whose band, core, and glow are all dark has nothing to draw");
        }
    }
}
