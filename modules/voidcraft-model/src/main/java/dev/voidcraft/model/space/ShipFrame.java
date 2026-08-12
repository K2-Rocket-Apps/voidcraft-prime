package dev.voidcraft.model.space;

import java.util.Objects;

/**
 * A ship's placement in the world: the transform between {@link CoordinateSpace#MODEL} and
 * {@link CoordinateSpace#WORLD}, plus the {@link CoordinateSpace#BODY} origin that comes with it.
 *
 * <p><b>Anchored, not translated.</b> The transform is stored as a model anchor, the world point
 * that anchor sits at, an orientation, and a uniform scale:
 *
 * <pre>{@code world = worldAnchor + rotation * (scale * (model - modelAnchor))}</pre>
 *
 * <p>Storing a raw translation instead would be algebraically identical and numerically worse: it
 * would rotate a large number and subtract afterwards, where this form takes the difference first,
 * while both operands are large and close together.
 *
 * <p><b>Measured, because an earlier revision asserted a figure that was wrong by five orders and
 * pointed at a test that could not have shown it.</b> Against a {@code BigDecimal}-exact reference
 * over a &plusmn;128&nbsp;m grid, maximum round-trip error is:
 *
 * <pre>{@code
 * modelAnchor      worldAnchor        anchored     stored translation
 * (0,0,0)          world limit        2.4e-9 m     2.4e-9 m   (identical)
 * (2e5,64,2e5)     world limit        2.4e-9 m     2.6e-9 m
 * (2e7,64,2e7)     world limit        3.7e-9 m     7.5e-9 m
 * (2e7,64,2e7)     (0,320,0)          2.8e-14 m    7.5e-9 m
 * }</pre>
 *
 * <p>Two things follow. The win is real but it is nanometres at the world limit, not the
 * micrometre-versus-millimetre an earlier revision claimed; and it comes from the <i>model</i>
 * anchor being large, not the world one — with a zero model anchor the two formulations are
 * bit-identical, which is why the golden tests now use a non-zero anchor and compare against an
 * explicit translation-form reference.
 *
 * <p><b>Body space.</b> The model anchor is the rigid body's origin, so a body offset is the
 * scaled displacement of a model point from that anchor. The anchor is not assumed to be the
 * centre of mass; see {@link BodyOffset}. Model and body share axes and orientation and differ in
 * origin — and, at a scale Voidcraft refuses, in unit length, which is one more reason the refusal
 * has to be airtight rather than advisory.
 *
 * <p><b>Scale.</b> Carried so an adapter can report what it observed, not because Voidcraft
 * supports it. ADR-0006 requires the Ship API to refuse a ship whose scale is not exactly
 * {@code 1.0}: no run has ever measured how a scaled Valkyrien Skies ship reports mass, inertia,
 * or force, and a wrong answer there is wrong hit mapping and wrong thrust rather than a cosmetic
 * defect. {@link #isUnitScale()} is what the ports check.
 *
 * @param dimension the dimension the ship is in
 * @param modelAnchor the model point the transform is anchored at, and the body origin
 * @param worldAnchor the world point {@code modelAnchor} currently sits at
 * @param rotation the orientation taking model axes onto world axes
 * @param scale the uniform scale factor; positive and finite
 */
public record ShipFrame(
        DimensionKey dimension,
        ModelPoint modelAnchor,
        WorldPoint worldAnchor,
        Rotation rotation,
        double scale) {

    public ShipFrame {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(modelAnchor, "modelAnchor");
        Objects.requireNonNull(worldAnchor, "worldAnchor");
        Objects.requireNonNull(rotation, "rotation");
        if (!Double.isFinite(scale) || scale <= 0.0) {
            throw new IllegalArgumentException("ship scale must be finite and positive, got " + scale);
        }
    }

    /**
     * Whether this ship is at the only scale Voidcraft supports.
     *
     * @return true when the scale is exactly one
     */
    public boolean isUnitScale() {
        return scale == 1.0;
    }

    /**
     * Convert a model-space location to world space.
     *
     * @param point the model point
     * @return the world point it currently occupies
     */
    public WorldPoint toWorld(ModelPoint point) {
        ModelVector offset = point.minus(modelAnchor);
        WorldVector rotated = rotation.rotate(scale == 1.0 ? offset : offset.scaled(scale));
        return worldAnchor.plus(rotated);
    }

    /**
     * Convert a world-space location to model space.
     *
     * @param point the world point
     * @return the model point that currently occupies it
     */
    public ModelPoint toModel(WorldPoint point) {
        ModelVector unrotated = rotation.unrotate(point.minus(worldAnchor));
        return modelAnchor.plus(scale == 1.0 ? unrotated : unrotated.scaled(1.0 / scale));
    }

    /**
     * Convert a free vector from ship axes to world axes.
     *
     * <p>Rotation only. A free vector has no position, so the anchor does not apply, and Voidcraft
     * does not scale forces, velocities, or headings with ship scale.
     *
     * @param vector the ship-axes vector
     * @return the same quantity on world axes
     */
    public WorldVector toWorld(ModelVector vector) {
        return rotation.rotate(vector);
    }

    /**
     * Convert a free vector from world axes to ship axes.
     *
     * @param vector the world-axes vector
     * @return the same quantity on ship axes
     */
    public ModelVector toModel(WorldVector vector) {
        return rotation.unrotate(vector);
    }

    /**
     * Convert a model-space location to an offset from the rigid body origin.
     *
     * @param point the model point
     * @return the body offset
     */
    public BodyOffset toBody(ModelPoint point) {
        ModelVector offset = point.minus(modelAnchor);
        return new BodyOffset(offset.x() * scale, offset.y() * scale, offset.z() * scale);
    }

    /**
     * Convert an offset from the rigid body origin back to a model-space location.
     *
     * @param offset the body offset
     * @return the model point
     */
    public ModelPoint fromBody(BodyOffset offset) {
        return modelAnchor.plus(new ModelVector(
                offset.x() / scale, offset.y() / scale, offset.z() / scale));
    }
}
