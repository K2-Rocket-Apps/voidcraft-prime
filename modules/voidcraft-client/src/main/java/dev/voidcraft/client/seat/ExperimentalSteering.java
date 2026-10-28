package dev.voidcraft.client.seat;

import dev.voidcraft.model.helm.PilotControlStyle;
import java.util.Optional;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Set 2 experiments produce bounded pilot requests, never simulated motion or ship mutations. */
public final class ExperimentalSteering {
    private final ComparisonSteering course = new ComparisonSteering();
    private final ComparisonSteering preview = new ComparisonSteering();
    private double horizontal;
    private double vertical;
    private boolean casting;
    private boolean flickArmed = true;
    private boolean mouseEvent;
    private int quietTicks;

    public void mouse(PilotControlStyle style, double x, double y, double sensitivity,
            Quaterniondc orientation, boolean clutch) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || x == 0 && y == 0) {
            return;
        }
        mouseEvent = true;
        double scale = FighterMouse.sensitivity(sensitivity);
        if (style == PilotControlStyle.SPRING_STICK) {
            horizontal = clamp(horizontal + x * scale, 60);
            vertical = clamp(vertical + y * scale, 60);
        } else if (style == PilotControlStyle.FLICK_STEPS && flickArmed) {
            horizontal = clamp(horizontal + x * scale, 1_000);
            vertical = clamp(vertical + y * scale, 1_000);
            if (Math.max(Math.abs(horizontal), Math.abs(vertical)) >= 24) {
                // 200 sensitivity-adjusted units are exactly 30 degrees, independent of event magnitude.
                boolean yaw = Math.abs(horizontal) >= Math.abs(vertical);
                course.mouse(PilotControlStyle.AIM_FOLLOW, yaw ? Math.copySign(200, horizontal) : 0,
                        yaw ? 0 : Math.copySign(200, vertical), 1, orientation);
                flickArmed = false;
                horizontal = 0;
                vertical = 0;
            }
        } else if (style == PilotControlStyle.COURSE_CAST) {
            clutch(clutch);
            if (casting) {
                preview.mouse(PilotControlStyle.AIM_FOLLOW, x, y, sensitivity, orientation);
            }
        }
    }

    /** Called once per 20 Hz client tick, including catch-up ticks, so decay is independent of render FPS. */
    public Axes sample(PilotControlStyle style, FighterMouse.Axes mouse, Quaterniondc orientation,
            int keyboardYaw, int roll, boolean stabilize, boolean clutch) {
        quietTicks = mouseEvent ? 0 : quietTicks + 1;
        mouseEvent = false;
        if (quietTicks >= 3) {
            flickArmed = true;
            if (style == PilotControlStyle.FLICK_STEPS) {
                horizontal = 0;
                vertical = 0;
            }
        }
        return switch (style) {
            case SPRING_STICK -> {
                Axes axes = new Axes(axis(vertical / 60 * 127), axis(-horizontal / 60 * 127), roll, 0, 0);
                double decay = Math.exp(-0.05 / 0.18);
                horizontal *= decay;
                vertical *= decay;
                yield axes;
            }
            case MOUSE_YOKE -> new Axes(mouse.pitch(), keyboardYaw, axis(roll - mouse.yaw()), 0, 0);
            case BANKED_TURNS -> new Axes(mouse.pitch(), mouse.yaw(), roll != 0 || !stabilize ? roll
                    : bank(orientation, -mouse.yaw() / 127.0 * Math.toRadians(40)), 0, 0);
            case MOUSE_STRAFE -> clutch ? new Axes(mouse.pitch(), mouse.yaw(), roll, 0, 0)
                    : new Axes(0, 0, roll, mouse.yaw(), -mouse.pitch());
            case FLICK_STEPS -> attitude(orientation, roll);
            case COURSE_CAST -> {
                clutch(clutch);
                yield casting ? new Axes(0, 0, roll, 0, 0) : attitude(orientation, roll);
            }
            default -> throw new IllegalArgumentException("use ComparisonSteering for set 1");
        };
    }

    private Axes attitude(Quaterniondc orientation, int roll) {
        var axes = course.sample(PilotControlStyle.AIM_FOLLOW, new FighterMouse.Axes(0, 0),
                orientation, 0, 0, roll, true);
        return new Axes(axes.pitch(), axes.yaw(), axes.roll(), 0, 0);
    }

    private void clutch(boolean down) {
        if (down && !casting) {
            preview.reset();
        } else if (!down && casting) {
            course.copyTarget(preview);
            preview.reset();
        }
        casting = down;
    }

    private static int bank(Quaterniondc orientation, double target) {
        if (orientation == null || !orientation.isFinite() || Math.abs(orientation.lengthSquared() - 1) > 1e-6) {
            return 0;
        }
        Vector3d up = new Quaterniond(orientation).conjugate().transform(new Vector3d(0, 1, 0));
        double projection = Math.hypot(up.x, up.y);
        if (projection < .1) {
            return 0;
        }
        double error = target - Math.atan2(up.x, up.y);
        error = Math.atan2(Math.sin(error), Math.cos(error));
        return axis(error * 127 * Math.min(1, (projection - .1) / .2));
    }

    public Optional<Vector3d> aimDirection() {
        return (casting ? preview : course).aimDirection();
    }

    public double horizontal() {
        return horizontal / 60;
    }

    public double vertical() {
        return vertical / 60;
    }

    public void reset() {
        course.reset();
        preview.reset();
        horizontal = 0;
        vertical = 0;
        casting = false;
        flickArmed = true;
        mouseEvent = false;
        quietTicks = 0;
    }

    private static double clamp(double value, double limit) {
        return Math.max(-limit, Math.min(limit, value));
    }

    private static int axis(double value) {
        return (int) Math.copySign(Math.min(127, Math.floor(Math.abs(value) + .5)), value);
    }

    /** Rotation and optional mouse strafe, all in the existing signed-byte request range. */
    public record Axes(int pitch, int yaw, int roll, int left, int up) {
    }
}
