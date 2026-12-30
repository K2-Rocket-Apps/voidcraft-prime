package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.tactical.holo.HoloPage;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import org.joml.Vector3d;

/** Project a requested contact view onto the firing ship's permitted chase orbit. */
final class TacticalLens {
    static final double INSET_PITCH = Math.atan(.34);

    private TacticalLens() {
    }

    // Tac.close rotates the return vector in the XZ plane. Guns.camera adds azimuth instead.
    static double insetYaw(double seconds) {
        return -.35 * Math.sin(seconds * .25);
    }

    static String sizeBand(int bucket, int count) {
        if (bucket < 0 || bucket >= count) {
            return "";
        }
        double width = DisclosureMatrix.SIZE_SCALE_METRES / count;
        int lower = (int) Math.floor(bucket * width);
        int upper = (int) Math.ceil((bucket + 1) * width) - 1;
        return bucket == count - 1 ? lower + "+ M" : lower + "-" + upper + " M";
    }

    static boolean coversTerrain(HoloPage page, boolean bridge, boolean secondary, boolean overlay) {
        return bridge && !secondary && !overlay && switch (page) {
            case TARGET, BATTLESPACE, WEAPONS, DEFENSE, FLEET -> true;
            case VIEW -> false;
        };
    }

    static Vector3d offset(Vector3d to, Vector3d up, double base, double limit, double yaw, double pitch) {
        double distance = to.length();
        var forward = new Vector3d(to).normalize();
        var across = new Vector3d(up).cross(forward).normalize();
        var level = new Vector3d(across).cross(up);
        double turn = Math.max(-1.45, Math.min(1.45, yaw));
        // The requested eye is pitched above the deck, independent of the contact's elevation.
        // Resolve its direction into components along and perpendicular to the sightline.
        var ray = level.mul(-Math.cos(turn) * Math.cos(pitch))
                .fma(-Math.sin(turn) * Math.cos(pitch), across).fma(Math.sin(pitch), up);
        double axial = -ray.dot(forward);
        var tangent = ray.fma(axial, forward);
        double angle = Math.atan2(tangent.length(), axial);
        // Beyond the tangent point there is no eye on our own orbit that can see this angle.
        angle = Math.min(angle, Math.asin(Math.min(1, limit / distance)));
        if (tangent.lengthSquared() < 1e-16) {
            return forward.mul(-base);
        }
        double sine = Math.sin(angle), cosine = Math.cos(angle);
        double closest = distance * sine;
        double radius = Math.max(base, Math.min(limit, closest + .08 * base));
        // Pick the far intersection so the camera stays on our side of the contact.
        double range = distance * cosine + Math.sqrt(Math.max(0, radius * radius - closest * closest));
        return forward.mul(distance - range * cosine).add(tangent.normalize().mul(range * sine));
    }
}
