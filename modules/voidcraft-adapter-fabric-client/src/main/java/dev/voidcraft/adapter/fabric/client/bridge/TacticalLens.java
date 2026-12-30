package dev.voidcraft.adapter.fabric.client.bridge;

import org.joml.Vector3d;

/** Project a requested contact view onto the firing ship's permitted chase orbit. */
final class TacticalLens {
    private TacticalLens() {
    }

    static Vector3d offset(Vector3d to, Vector3d up, double base, double limit, double yaw, double pitch) {
        double distance = to.length();
        var forward = new Vector3d(to).normalize();
        var across = new Vector3d(up).cross(forward).normalize();
        var above = new Vector3d(forward).cross(across);
        double turn = Math.max(-1.45, Math.min(1.45, yaw));
        double angle = Math.acos(Math.cos(pitch) * Math.cos(turn));
        // Beyond the tangent point there is no eye on our own orbit that can see this angle.
        angle = Math.min(angle, Math.asin(Math.min(1, limit / distance)));
        var tangent = above.mul(Math.sin(pitch)).sub(across.mul(Math.sin(turn) * Math.cos(pitch)));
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
