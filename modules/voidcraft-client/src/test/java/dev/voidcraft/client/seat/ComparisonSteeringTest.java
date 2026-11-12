package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.PilotControlStyle;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

class ComparisonSteeringTest {
    private final ComparisonSteering steering = new ComparisonSteering();
    private final Quaterniond upright = new Quaterniond();
    private final FighterMouse.Axes neutral = new FighterMouse.Axes(0, 0);

    @Test
    void virtualStickRetainsOffsetUntilRecenterAndScalesSensitivity() {
        steering.mouse(PilotControlStyle.MOUSE_HELM, 60, -60, 1, upright);
        var a = sample(PilotControlStyle.MOUSE_HELM, upright, 0, 0, 0, true);
        assertTrue(a.yaw() < 0 && a.pitch() < 0);
        assertEquals(a, sample(PilotControlStyle.MOUSE_HELM, upright, 0, 0, 0, true));
        steering.reset();
        assertEquals(0, sample(PilotControlStyle.MOUSE_HELM, upright, 0, 0, 0, true).yaw());
        steering.mouse(PilotControlStyle.MOUSE_HELM, 60, 0, 2, upright);
        assertEquals(-127, sample(PilotControlStyle.MOUSE_HELM, upright, 0, 0, 0, true).yaw());
    }

    @Test
    void directAndAcroUseOnlyTheCurrentRelativeSampleWithoutLeveling() {
        for (var style : new PilotControlStyle[] {PilotControlStyle.DIRECT_MOUSELOOK, PilotControlStyle.ACRO_DRIFT}) {
            var inverted = new Quaterniond().rotateZ(Math.PI);
            var a = steering.sample(style, new FighterMouse.Axes(-35, 67), inverted, 127, 127, -127, true);
            assertEquals(-35, a.pitch());
            assertEquals(67, a.yaw());
            assertEquals(-127, a.roll());
            assertEquals(0, sample(style, inverted, 0, 0, 0, true).roll());
            assertEquals(0, sample(style, inverted, 0, 0, 0, true).yaw());
        }
    }

    @Test
    void keyboardIgnoresEveryMouseDelta() {
        steering.mouse(PilotControlStyle.KEYBOARD_HELM, 500, 400, 4, upright);
        var a = steering.sample(PilotControlStyle.KEYBOARD_HELM, new FighterMouse.Axes(127, -127),
                upright, -127, 127, 127, true);
        assertEquals(-127, a.pitch());
        assertEquals(127, a.yaw());
        assertEquals(127, a.roll());
    }

    @Test
    void droneLevelsOnlyRollWithManualOverrideAndNoSingularityAtVerticalPitch() {
        var banked = new Quaterniond().rotateZ(0.5);
        assertTrue(sample(PilotControlStyle.DRONE_ASSIST, banked, 0, 0, 0, true).roll() < 0);
        assertEquals(127, sample(PilotControlStyle.DRONE_ASSIST, banked, 0, 0, 127, true).roll());
        assertEquals(0, sample(PilotControlStyle.DRONE_ASSIST, banked, 0, 0, 0, false).roll());
        assertEquals(0, sample(PilotControlStyle.DRONE_ASSIST,
                new Quaterniond().rotateX(Math.PI / 2).rotateZ(0.8), 0, 0, 0, true).roll());
        var inverted = sample(PilotControlStyle.DRONE_ASSIST, new Quaterniond().rotateZ(Math.PI), 0, 0, 0, true);
        assertTrue(Math.abs(inverted.roll()) > 0 && Math.abs(inverted.roll()) <= 127);
    }

    @Test
    void aimFollowsTheQuaternionTargetAndResetsOnContextBoundaries() {
        steering.mouse(PilotControlStyle.AIM_FOLLOW, 100, -40, 1, upright);
        var a = sample(PilotControlStyle.AIM_FOLLOW, upright, 0, 0, 0, true);
        assertTrue(a.yaw() < 0 && a.pitch() < 0);
        Quaterniond target = new Quaterniond().rotateXYZ(Math.toRadians(-6), Math.toRadians(-15), 0);
        var arrived = sample(PilotControlStyle.AIM_FOLLOW, target, 0, 0, 0, true);
        assertEquals(0, arrived.pitch());
        assertEquals(0, arrived.yaw());
        assertEquals(0, arrived.roll());
        steering.reset();
        assertEquals(0, sample(PilotControlStyle.AIM_FOLLOW, upright, 0, 0, 0, true).yaw());
    }

    @Test
    void aimBoundsQueuedHeadingAndUsesTheShortestQuaternionHemisphere() {
        steering.mouse(PilotControlStyle.AIM_FOLLOW, 1_000, 0, 1, upright);
        var far = sample(PilotControlStyle.AIM_FOLLOW, upright, 0, 0, 0, true);
        assertEquals(-127, far.yaw());
        var limit = new Quaterniond().rotateY(-Math.PI / 2);
        assertEquals(0, sample(PilotControlStyle.AIM_FOLLOW, limit, 0, 0, 0, true).yaw());
        limit.set(-limit.x, -limit.y, -limit.z, -limit.w);
        assertEquals(0, sample(PilotControlStyle.AIM_FOLLOW, limit, 0, 0, 0, true).yaw());
    }

    private ComparisonSteering.Axes sample(PilotControlStyle style, Quaterniond pose,
            int pitch, int yaw, int roll, boolean stabilize) {
        return steering.sample(style, neutral, pose, pitch, yaw, roll, stabilize);
    }
}
