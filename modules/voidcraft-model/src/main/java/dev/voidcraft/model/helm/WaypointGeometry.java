package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * The one place a navigation waypoint crosses from world space onto a ship's own axes (Issue #283).
 *
 * <p>A waypoint is typed, marked and carried in <b>world</b> coordinates — the numbers a player
 * reads off their own screen — and a stick is on <b>ship</b> axes. Every conversion between the two
 * that the autopilot, the Helm readout and Mark Here make goes through a named method here, so
 * none of them mixes the two spaces inline (AGENTS.md: "never mix world, ship, block, render, or
 * physics coordinates without named conversion boundaries and tests").
 *
 * <p><b>The ship's position is her frame's world anchor</b>: the world point her body origin sits
 * at, which is where a Valkyrien Skies ship's centre of mass is and what {@code inspect flight}'s
 * pose line prints. It is not where the pilot is standing, and a waypoint is reached when that
 * point, not the bridge, arrives at it.
 *
 * <p>Compass bearings use the Helm's own heading convention (ADR-0062, {@code ShipAttitude}):
 * degrees clockwise seen from above, zero along world {@code +Z}, so a bearing can be read against
 * the Attitude row's heading directly.
 */
public final class WaypointGeometry {

    /** Below this horizontal length a direction has no compass bearing. */
    private static final double BEARING_EPSILON_METRES = 1.0e-6;

    private WaypointGeometry() {
    }

    /**
     * Where the ship is, in world space: the point a waypoint is flown to and Mark Here records.
     *
     * @param frame the ship's frame
     * @return her frame's world anchor
     */
    public static WorldPoint shipPosition(ShipFrame frame) {
        return Objects.requireNonNull(frame, "frame").worldAnchor();
    }

    /**
     * From the ship to a world point, on world axes.
     *
     * @param frame the ship's frame
     * @param point the world point
     * @return the world-axes offset
     */
    public static WorldVector worldOffset(ShipFrame frame, WorldPoint point) {
        Objects.requireNonNull(point, "point");
        return point.minus(shipPosition(frame));
    }

    /**
     * A world-axes vector on the ship's own axes: where a demand has to be expressed for the stick.
     *
     * @param frame the ship's frame
     * @param world the world-axes vector
     * @return the same vector on ship axes ({@code +X} port, {@code +Y} up, {@code +Z} bow)
     */
    public static ModelVector onShipAxes(ShipFrame frame, WorldVector world) {
        Objects.requireNonNull(frame, "frame");
        return frame.toModel(Objects.requireNonNull(world, "world"));
    }

    /**
     * From the ship to a world point, on the ship's own axes.
     *
     * @param frame the ship's frame
     * @param point the world point
     * @return the offset on ship axes
     */
    public static ModelVector shipOffset(ShipFrame frame, WorldPoint point) {
        return onShipAxes(frame, worldOffset(frame, point));
    }

    /**
     * The compass bearing of a world-axes direction, in the Helm's heading convention.
     *
     * @param direction a world-axes direction; only its horizontal part is read
     * @return degrees in {@code [0, 360)}, empty when the direction is vertical or zero
     */
    public static OptionalDouble compassBearingDegrees(WorldVector direction) {
        Objects.requireNonNull(direction, "direction");
        if (Math.hypot(direction.x(), direction.z()) < BEARING_EPSILON_METRES) {
            return OptionalDouble.empty();
        }
        double degrees = Math.toDegrees(Math.atan2(-direction.x(), direction.z()));
        return OptionalDouble.of(degrees < 0.0 ? degrees + 360.0 : degrees >= 360.0 ? degrees - 360.0 : degrees);
    }

    /**
     * The compass bearing from the ship to a world point.
     *
     * @param frame the ship's frame
     * @param point the world point
     * @return degrees in {@code [0, 360)}, empty when the point is straight above or below her
     */
    public static OptionalDouble bearingDegrees(ShipFrame frame, WorldPoint point) {
        return compassBearingDegrees(worldOffset(frame, point));
    }

    /**
     * How far the ship would have to turn about her own up axis to bring her bow onto a world
     * direction, positive to port.
     *
     * <p>Ship axes are right-handed with the bow at {@code +Z} and port at {@code +X} (ADR-0062), so
     * a positive rotation about {@code +Y} swings the bow to port. The sign here is that rotation's:
     * a positive answer is what a positive yaw stick closes.
     *
     * @param frame the ship's frame
     * @param direction the world-axes direction to face; only its part in her own horizontal plane
     *     counts
     * @return radians in {@code (-π, π]}, zero when the direction has no horizontal part on her axes
     */
    public static double turnToFaceRadians(ShipFrame frame, WorldVector direction) {
        ModelVector onShip = onShipAxes(frame, direction);
        if (Math.hypot(onShip.x(), onShip.z()) < BEARING_EPSILON_METRES) {
            return 0.0;
        }
        return Math.atan2(onShip.x(), onShip.z());
    }

    /**
     * The world point to keep her bow on so that a target stands at a given bearing off her bow
     * (ADR-0087): zero is dead ahead, {@code +90} her port beam, {@code -90} her starboard beam,
     * {@code 180} dead astern, in {@link #turnToFaceRadians}'s sign.
     *
     * <p>The offset to the target is carried onto her own axes, turned about her own up axis by the
     * aspect's opposite, and carried back through the same frame, so the answer never depends on
     * which way the world's axes happen to run. Keeping her bow on the point this returns is what
     * puts the target on the named bearing; its height is the target's own.
     *
     * @param frame the ship's frame
     * @param target the world point to hold off her bow
     * @param aspectDegrees where the target should stand, degrees off her bow, positive to port
     * @return the point to face; the target itself when the aspect is zero
     */
    public static WorldPoint facePointForAspect(ShipFrame frame, WorldPoint target, double aspectDegrees) {
        Objects.requireNonNull(target, "target");
        if (!Double.isFinite(aspectDegrees)) {
            throw new IllegalArgumentException("aspect must be finite, got " + aspectDegrees);
        }
        if (aspectDegrees == 0.0) {
            return target;
        }
        ModelVector onShip = shipOffset(frame, target);
        double turn = Math.toRadians(-aspectDegrees);
        double cos = Math.cos(turn);
        double sin = Math.sin(turn);
        ModelVector turned = new ModelVector(
                onShip.x() * cos + onShip.z() * sin, onShip.y(), -onShip.x() * sin + onShip.z() * cos);
        return shipPosition(frame).plus(frame.toWorld(turned));
    }
}
