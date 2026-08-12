package dev.voidcraft.model.space;

/**
 * An offset from a ship's rigid-body origin, in metres, on the ship's own axes.
 *
 * <p>The body origin is the model point the ship's transform is anchored at — Valkyrien Skies'
 * {@code positionInModel}. <b>ADR-0006 does not assume it is the centre of mass.</b> The centre of
 * mass is reported separately by {@code ShipKinematics} and moves as the ship is damaged and
 * repaired, so computing a torque arm from a body offset would silently produce the wrong torque
 * on a ship that has lost a reactor. Torque arms are taken in model space against the reported
 * centre of mass.
 *
 * <p>This is a point-like value, not a free vector: it names a place on the ship. A force expressed
 * on ship axes is a {@link ModelVector}.
 *
 * @param x metres from the body origin along the ship's local x axis
 * @param y metres from the body origin along the ship's local y axis
 * @param z metres from the body origin along the ship's local z axis
 */
public record BodyOffset(double x, double y, double z) implements SpatialValue {

    /** The body origin itself. */
    public static final BodyOffset ZERO = new BodyOffset(0, 0, 0);

    public BodyOffset {
        Coordinates.requireFinite(x, y, z);
    }

    @Override
    public CoordinateSpace space() {
        return CoordinateSpace.BODY;
    }

    /**
     * The distance from the body origin, in metres.
     *
     * @return the length of this offset
     */
    public double length() {
        return Coordinates.length(x, y, z);
    }
}
