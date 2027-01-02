package dev.voidcraft.adapter.fabric.client.fighter;

import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;

/**
 * The fighter's cameras. Every one of them looks exactly where the crosshair aims; what differs is where it stands.
 * Lag and shake move the camera, never the way it looks, so they give a feeling of speed and cost no accuracy.
 */
public final class FighterView {

    enum Mode {
        /** Behind her, close: the whole fighter and the fight. */
        CHASE("CHASE", 25, 7.5, 1.0),
        /** Behind her, further out: who is beside and behind her. */
        WIDE("WIDE CHASE", 42, 12, 1.0),
        /** In the seat, the canopy frame round the view. */
        COCKPIT("COCKPIT", 0, 0, 1.06),
        /** On the nose, nothing in the way. */
        NOSE("NOSE", 0, 0, 1.12);

        private final String label;
        private final double back;
        private final double over;
        private final double wide;

        Mode(String label, double back, double over, double wide) {
            this.label = label;
            this.back = back;
            this.over = over;
            this.wide = wide;
        }

        String label() {
            return label;
        }

        boolean inside() {
            return back == 0;
        }
    }

    private static final ModelVector NOSE_EYE = new ModelVector(0, 0.2, 13.5);

    private static Mode mode = Mode.CHASE;
    private static WorldVector lag = WorldVector.ZERO;
    private static WorldVector smooth = WorldVector.ZERO;
    private static double shake;
    private static double rumble;
    private static double wider;
    private static double time;
    private static double fov = 70;
    private static Rotation rolled = Rotation.IDENTITY;
    private static double lean;

    private FighterView() {
    }

    static Mode mode() {
        return mode;
    }

    static void next() {
        mode = Mode.values()[(mode.ordinal() + 1) % Mode.values().length];
        lag = WorldVector.ZERO;
        FighterHud.say(mode.label());
    }

    static void shake(double amount) {
        shake = Math.min(1.6, shake + amount);
    }

    static void frame(double dt) {
        FighterCraft craft = FighterPilot.craft();
        time += dt;
        shake *= Math.exp(-5 * dt);
        rumble += ((craft.boosting() ? 1 : 0) - rumble) * (1 - Math.exp(-6 * dt));
        // The camera hangs back while she gains speed and swings wide while she turns, then catches up.
        smooth = smooth.plus(craft.velocity().minus(smooth).scaled(1 - Math.exp(-4.5 * dt)));
        WorldVector behind = smooth.minus(craft.velocity()).scaled(0.11);
        double far = behind.length();
        lag = far > 9 ? behind.scaled(9 / far) : behind;
        double max = craft.tuning().max();
        double speed = craft.speed();
        double target = 9 * Math.min(1, speed / max)
                + 15 * FighterMath.clamp((speed - max) / (craft.tuning().boost() - max), 0, 1)
                + (craft.boosting() ? 4 : 0);
        wider += (target - wider) * (1 - Math.exp(-5 * dt));
        // In a chase view the picture leans a little way into her bank.
        ModelVector up = FighterPilot.aim().unrotate(craft.attitude().rotate(FighterMath.UP));
        double bank = mode.inside() ? 0 : Math.atan2(-up.x(), up.y()) * 0.12;
        lean += (FighterMath.clamp(bank, -0.25, 0.25) - lean) * (1 - Math.exp(-6 * dt));
        rolled = lean == 0 ? FighterPilot.view() : FighterMath.turned(FighterPilot.view(), 0, 0, lean);
    }

    /** @return whether the main view is one of these */
    public static boolean on() {
        return FighterPilot.active();
    }

    /** @return whether the camera is in or on the hull, where the pilot's own body must not be drawn */
    public static boolean inside() {
        return on() && mode.inside();
    }

    /** @return this frame's camera while a fighter is flown */
    public static Optional<ChaseCamera.Pose> camera() {
        if (!on()) {
            return Optional.empty();
        }
        return Optional.of(pose(eye(), rolled, mode.back));
    }

    /** @return the game's own yaw, pitch and roll for a camera turned this way */
    static ChaseCamera.Pose pose(WorldPoint eye, Rotation turned, double back) {
        WorldVector f = turned.rotate(FighterMath.NOSE);
        WorldVector left = turned.rotate(FighterMath.LEFT);
        double yaw = Math.atan2(-f.x(), f.z());
        double pitch = -Math.asin(FighterMath.clamp(f.y(), -1, 1));
        // Which way is left for a camera at this yaw with no roll, and how far hers is from it.
        WorldVector level = new WorldVector(Math.cos(yaw), 0, Math.sin(yaw));
        WorldVector up = f.cross(level);
        double roll = Math.atan2(left.dot(up), left.dot(level));
        return new ChaseCamera.Pose(eye.x(), eye.y(), eye.z(), (float) Math.toDegrees(yaw),
                (float) Math.toDegrees(pitch), back, (float) Math.toDegrees(roll));
    }

    /** @return the way the picture is turned */
    static Rotation turn() {
        return rolled;
    }

    static WorldPoint eye() {
        FighterCraft craft = FighterPilot.craft();
        double shiver = shake * 0.5 + rumble * 0.05;
        ModelVector jolt = new ModelVector(Math.sin(time * 71) * shiver, Math.sin(time * 83 + 1) * shiver,
                Math.sin(time * 59 + 2) * shiver * 0.5);
        WorldPoint at = FighterPilot.at();
        if (mode.inside()) {
            ModelVector seat = mode == Mode.COCKPIT ? FighterPilot.seatEye() : NOSE_EYE;
            ModelVector small = jolt.scaled(0.12);
            return at.plus(craft.attitude().rotate(new ModelVector(seat.x() + small.x(), seat.y() + small.y(),
                    seat.z() + small.z())));
        }
        WorldVector stand = rolled.rotate(new ModelVector(jolt.x(), mode.over + jolt.y(), -mode.back));
        return at.plus(stand).plus(lag);
    }

    /** @return the world's field of view: wider the faster she goes, and widest under boost */
    public static double fov(double own) {
        if (!on()) {
            return own;
        }
        fov = Math.min(125, own * mode.wide + wider);
        return fov;
    }

    /** @return the field of view the last frame was drawn with, degrees top to bottom */
    static double lastFov() {
        return fov;
    }
}
