package dev.voidcraft.client.seat;

import dev.voidcraft.model.helm.PilotControlStyle;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Local input/attitude requests for the comparison chairs; this never writes a ship's pose or velocity. */
public final class ComparisonSteering {
    private static final double STICK_RANGE = 120;
    private static final double MAX_LEAD = Math.PI / 2;
    private double horizontal;
    private double vertical;
    private Quaterniond target;

    /** Minecraft sensitivity is already applied; the flight sensitivity scales the retained offset/target. */
    public void mouse(PilotControlStyle style, double x, double y, double sensitivity, Quaterniondc orientation) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) {
            return;
        }
        double scale = FighterMouse.sensitivity(sensitivity);
        if (style == PilotControlStyle.MOUSE_HELM) {
            horizontal = clamp(horizontal + x * scale, STICK_RANGE);
            vertical = clamp(vertical + y * scale, STICK_RANGE);
        } else if (style == PilotControlStyle.AIM_FOLLOW && valid(orientation)) {
            capture(orientation);
            // Bound each event too: a corrupt mouse delta must not wrap through arbitrarily many revolutions.
            target.rotateXYZ(Math.toRadians(clamp(y * scale * 0.15, 90)),
                    Math.toRadians(clamp(-x * scale * 0.15, 90)), 0).normalize();
            boundTarget(orientation);
        }
    }

    /** Sample once per client tick. Manual roll is independent; only Drone Assist introduces world-up. */
    public Axes sample(PilotControlStyle style, FighterMouse.Axes mouse, Quaterniondc orientation,
            int keyboardPitch, int keyboardYaw, int roll, boolean stabilize) {
        return switch (style) {
            case MOUSE_HELM -> new Axes(stick(vertical), stick(-horizontal), roll);
            case KEYBOARD_HELM -> new Axes(keyboardPitch, keyboardYaw, roll);
            case DRONE_ASSIST -> new Axes(mouse.pitch(), mouse.yaw(),
                    roll != 0 || !stabilize ? roll : levelRoll(orientation));
            case AIM_FOLLOW -> aim(orientation, roll);
            case DIRECT_MOUSELOOK, ACRO_DRIFT -> new Axes(mouse.pitch(), mouse.yaw(), roll);
            default -> throw new IllegalArgumentException("use ExperimentalSteering for set 2");
        };
    }

    public void reset() {
        horizontal = 0;
        vertical = 0;
        target = null;
    }

    /** Commit a separately previewed course by value; the preview can subsequently change independently. */
    void copyTarget(ComparisonSteering preview) {
        target = preview.target == null ? null : new Quaterniond(preview.target);
    }

    /** Normalized retained joystick offsets for a small HUD marker. */
    public double horizontal() {
        return horizontal / STICK_RANGE;
    }

    public double vertical() {
        return vertical / STICK_RANGE;
    }

    /** World-space heading of the aim target, for the existing camera projection only. */
    public java.util.Optional<Vector3d> aimDirection() {
        return target == null ? java.util.Optional.empty()
                : java.util.Optional.of(target.transform(new Vector3d(0, 0, 1)));
    }

    private Axes aim(Quaterniondc orientation, int roll) {
        if (!valid(orientation)) {
            reset();
            return new Axes(0, 0, roll);
        }
        capture(orientation);
        target.rotateZ(roll / 127.0 * Math.PI / 2 * 0.05).normalize();
        boundTarget(orientation);
        Quaterniond error = new Quaterniond(orientation).conjugate().mul(target).normalize();
        if (error.w < 0) {
            error.set(-error.x, -error.y, -error.z, -error.w);
        }
        double sine = Math.sqrt(error.x * error.x + error.y * error.y + error.z * error.z);
        if (sine < 1e-9) {
            return new Axes(0, 0, 0);
        }
        double angle = 2 * Math.atan2(sine, error.w);
        double scale = angle / sine * 2 / (Math.PI / 2) * 127;
        return new Axes(axis(error.x * scale), axis(error.y * scale), axis(error.z * scale));
    }

    private void capture(Quaterniondc orientation) {
        if (target == null) {
            target = new Quaterniond(orientation).normalize();
        }
    }

    private void boundTarget(Quaterniondc orientation) {
        double cosine = Math.min(1, Math.abs(orientation.dot(target)));
        double angle = 2 * Math.acos(cosine);
        if (angle > MAX_LEAD) {
            target = new Quaterniond(orientation).slerp(target, MAX_LEAD / angle).normalize();
        }
    }

    private static int levelRoll(Quaterniondc orientation) {
        if (!valid(orientation)) {
            return 0;
        }
        Vector3d up = new Quaterniond(orientation).conjugate().transform(new Vector3d(0, 1, 0));
        double projection = Math.hypot(up.x, up.y);
        // Fade out near vertical: there is no defined world-up roll reference looking straight up/down.
        if (projection < 0.1) {
            return 0;
        }
        double fade = Math.min(1, (projection - 0.1) / 0.2);
        return axis(-Math.atan2(up.x, up.y) * 127 * fade);
    }

    private static boolean valid(Quaterniondc orientation) {
        return orientation != null && orientation.isFinite() && Math.abs(orientation.lengthSquared() - 1) < 1e-6;
    }

    private static int stick(double offset) {
        double magnitude = Math.max(0, (Math.abs(offset) - 3) / (STICK_RANGE - 3));
        return axis(Math.copySign(magnitude * 127, offset));
    }

    private static int axis(double value) {
        return (int) Math.copySign(Math.min(127, Math.floor(Math.abs(value) + 0.5)), value);
    }

    private static double clamp(double value, double limit) {
        return Math.max(-limit, Math.min(limit, value));
    }

    public record Axes(int pitch, int yaw, int roll) {
    }
}
