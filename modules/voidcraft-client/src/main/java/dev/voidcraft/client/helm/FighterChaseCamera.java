package dev.voidcraft.client.helm;

/** Client-only fighter camera geometry and bounded orbit/zoom state (ADR-0140). */
public final class FighterChaseCamera {

    private double orbitYaw;
    private double orbitPitch;
    private double zoom = 1;

    /** Adds Minecraft mouse angles in the ship's own frame. */
    public void orbit(double yawDegrees, double pitchDegrees) {
        if (Double.isFinite(yawDegrees) && Double.isFinite(pitchDegrees)) {
            orbitYaw = Math.IEEEremainder(orbitYaw + yawDegrees % 360, 360);
            orbitPitch = Math.max(-85, Math.min(85, orbitPitch + pitchDegrees));
        }
    }

    /** Faces the bow again while retaining the selected zoom. */
    public void recenter() {
        orbitYaw = 0;
        orbitPitch = 0;
    }

    /** Multiplies zoom within the presentation-only range [0.5, 2]. */
    public void zoom(double factor) {
        if (Double.isFinite(factor) && factor > 0) {
            zoom = Math.max(0.5, Math.min(2, zoom * factor));
        }
    }

    /** Clears the previous seat/session's camera state. */
    public void reset() {
        recenter();
        zoom = 1;
    }

    public double orbitYaw() {
        return orbitYaw;
    }

    public double orbitPitch() {
        return orbitPitch;
    }

    public double zoom() {
        return zoom;
    }

    /**
     * Places the eye in the rendered ship frame. Forward and up are world-space render directions;
     * maxEyeOffset is a world-space radius within the client's render distance. No player state is used.
     */
    public ChaseCamera.Pose behind(double centreX, double centreY, double centreZ,
            double forwardX, double forwardY, double forwardZ, double upX, double upY, double upZ,
            double lengthMetres, double maxEyeOffset) {
        Vector forward = new Vector(forwardX, forwardY, forwardZ).unit();
        Vector left = new Vector(upX, upY, upZ).cross(forward).unit();
        Vector up = forward.cross(left).unit();
        double yaw = Math.toRadians(orbitYaw);
        double pitch = Math.toRadians(orbitPitch);
        Vector heading = forward.times(Math.cos(yaw)).plus(left.times(-Math.sin(yaw)));
        Vector orbitForward = heading.times(Math.cos(pitch)).plus(up.times(-Math.sin(pitch)));
        Vector orbitUp = up.times(Math.cos(pitch)).plus(heading.times(Math.sin(pitch)));
        double length = Double.isFinite(lengthMetres) ? Math.max(0, lengthMetres) : 0;
        double limit = Double.isFinite(maxEyeOffset) ? Math.max(0, maxEyeOffset) : ChaseCamera.MAX_DISTANCE;
        double distance = Math.min(ChaseCamera.distanceFor(length) * zoom,
                limit / Math.hypot(1, ChaseCamera.HEIGHT_SHARE));
        Vector centre = new Vector(centreX, centreY, centreZ);
        Vector eye = centre.plus(orbitForward.times(-distance))
                .plus(orbitUp.times(distance * ChaseCamera.HEIGHT_SHARE));
        Vector look = centre.plus(forward.times(length * 0.5)).plus(eye.times(-1)).unit();
        Vector cameraLeft = orbitUp.cross(look).unit();
        Vector cameraUp = look.cross(cameraLeft).unit();
        double horizontal = Math.hypot(look.x, look.z);
        // At a vertical look direction retain the ship's up axis as the yaw reference.
        double cameraYaw = horizontal < 1e-9
                ? Math.atan2(cameraUp.x, -cameraUp.z) : Math.atan2(-look.x, look.z);
        double cameraPitch = -Math.atan2(look.y, horizontal);
        Vector baseLeft = new Vector(Math.cos(cameraYaw), 0, Math.sin(cameraYaw));
        Vector baseUp = new Vector(-Math.sin(cameraYaw) * Math.sin(cameraPitch), Math.cos(cameraPitch),
                Math.cos(cameraYaw) * Math.sin(cameraPitch));
        double roll = Math.atan2(-cameraUp.dot(baseLeft), cameraUp.dot(baseUp));
        return new ChaseCamera.Pose(eye.x, eye.y, eye.z, (float) Math.toDegrees(cameraYaw),
                (float) Math.toDegrees(cameraPitch), distance, (float) Math.toDegrees(roll));
    }

    private record Vector(double x, double y, double z) {
        Vector plus(Vector other) {
            return new Vector(x + other.x, y + other.y, z + other.z);
        }

        Vector times(double factor) {
            return new Vector(x * factor, y * factor, z * factor);
        }

        double dot(Vector other) {
            return x * other.x + y * other.y + z * other.z;
        }

        Vector cross(Vector other) {
            return new Vector(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x);
        }

        Vector unit() {
            double length = Math.sqrt(dot(this));
            if (!Double.isFinite(length) || length < 1e-12) {
                throw new IllegalArgumentException("camera directions must form a finite ship frame");
            }
            return times(1 / length);
        }
    }
}
