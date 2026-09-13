package dev.voidcraft.model.sensor;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * The observer-relative geometry a sweep answers in.
 *
 * <p>Issue #34 recorded that bearing and range are properties of a pair rather than of a ship, and
 * kept them out of the truth object for that reason. This class is where they are computed: from
 * two points and a facing, as pure functions of their arguments — no ship, no registry, no truth
 * object.
 *
 * <p>Occlusion is the one term that needs a third body, and it is a bounded question by
 * construction — the caller supplies the candidate occluders it already had in hand from the same
 * sweep, so adding occlusion costs the sweep no new lookup and no new scan.
 */
public final class SensorGeometry {

    private SensorGeometry() {
    }

    /**
     * Bearing from one point to another, in degrees clockwise from north.
     *
     * <p>North is negative Z, matching Minecraft's own convention, so a bearing printed on a
     * Science console reads the same as the one on the player's compass. Height is deliberately
     * ignored: a bearing is a horizontal direction, and folding elevation into it would make two
     * contacts on the same heading at different altitudes plot on different bearings.
     *
     * @param from the observer
     * @param to the contact
     * @return the bearing, 0 inclusive to 360 exclusive
     */
    public static double bearingDegrees(WorldPoint from, WorldPoint to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        double east = to.x() - from.x();
        double south = to.z() - from.z();
        if (east == 0.0 && south == 0.0) {
            return 0.0;
        }
        double degrees = Math.toDegrees(Math.atan2(east, -south));
        double normalised = degrees % 360.0;
        return normalised < 0.0 ? normalised + 360.0 : normalised;
    }

    /**
     * The angle between an array's boresight and the direction to a contact.
     *
     * @param boresight the array's facing, in world space and non-zero
     * @param from the array
     * @param to the contact
     * @return the aspect, 0 to 180 degrees
     */
    public static double aspectDegrees(WorldVector boresight, WorldPoint from, WorldPoint to) {
        Objects.requireNonNull(boresight, "boresight");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        double boresightLength = boresight.length();
        if (boresightLength == 0.0) {
            throw new IllegalArgumentException("an array with no facing has no aspect");
        }
        WorldVector toContact = to.minus(from);
        double contactLength = toContact.length();
        if (contactLength == 0.0) {
            // A contact at the array itself is inside every arc. Refusing here would make a
            // docked or overlapping hull unobservable, which is the opposite of what an arc means.
            return 0.0;
        }
        double cosine = boresight.dot(toContact) / (boresightLength * contactLength);
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cosine))));
    }

    /**
     * Whether a hull sits across the line of sight between an observer and a contact.
     *
     * <p>The occluder is treated as a sphere of the given radius around its own anchor. That is
     * coarser than the hull's real shape and deliberately so: an exact block-level line of sight
     * would be a per-contact ray march through a ship's voxels every sweep, which is precisely the
     * unbounded per-tick work the architecture rules forbid. A bounding sphere answers the same
     * question at a fixed cost, and errs towards hiding the contact, which is the safe direction
     * for a confidentiality boundary.
     *
     * @param observer where the observing array is
     * @param contact where the contact is
     * @param occluder the candidate blocker's anchor
     * @param occluderRadiusMetres the blocker's bounding radius, non-negative
     * @return true when the blocker is between the two and close enough to the line
     */
    public static boolean occludes(
            WorldPoint observer, WorldPoint contact, WorldPoint occluder, double occluderRadiusMetres) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(occluder, "occluder");
        if (!Double.isFinite(occluderRadiusMetres) || occluderRadiusMetres < 0.0) {
            throw new IllegalArgumentException(
                    "occluder radius must be finite and non-negative, got " + occluderRadiusMetres);
        }
        WorldVector line = contact.minus(observer);
        double lineLengthSquared = line.dot(line);
        if (lineLengthSquared == 0.0) {
            return false;
        }
        WorldVector toOccluder = occluder.minus(observer);
        double along = toOccluder.dot(line) / lineLengthSquared;
        if (along <= 0.0 || along >= 1.0) {
            // Behind the observer or beyond the contact. Neither is between them, and clamping
            // instead would make a hull parked behind the observer block everything ahead.
            return false;
        }
        WorldVector closest = toOccluder.minus(line.scaled(along));
        return closest.dot(closest) <= occluderRadiusMetres * occluderRadiusMetres;
    }
}
