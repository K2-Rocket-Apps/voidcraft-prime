package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.PilotControlStyle;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

class ExperimentalSteeringTest {
    private final ExperimentalSteering steering = new ExperimentalSteering();
    private final Quaterniond pose = new Quaterniond();
    private final FighterMouse.Axes zero = new FighterMouse.Axes(0, 0);

    @Test
    void springReturnsToCenterWithoutOppositeMouseMovement() {
        steering.mouse(PilotControlStyle.SPRING_STICK, 60, -30, 1, pose, false);
        var first = sample(PilotControlStyle.SPRING_STICK, zero, false);
        assertTrue(first.yaw() < 0 && first.pitch() < 0);
        for (int i = 0; i < 30; i++) {
            sample(PilotControlStyle.SPRING_STICK, zero, false);
        }
        assertEquals(0, sample(PilotControlStyle.SPRING_STICK, zero, false).yaw());
    }

    @Test
    void yokeMapsHorizontalMouseToRollAndKeyboardToYaw() {
        var axes = steering.sample(PilotControlStyle.MOUSE_YOKE, new FighterMouse.Axes(-20, -70),
                pose, 50, 0, true, false);
        assertEquals(-20, axes.pitch());
        assertEquals(50, axes.yaw());
        assertEquals(70, axes.roll());
    }

    @Test
    void bankedTurnsBankIntoTheTurnAndRespectManualRollAndAssistToggle() {
        var turn = sample(PilotControlStyle.BANKED_TURNS, new FighterMouse.Axes(0, -80), false);
        assertTrue(turn.yaw() < 0 && turn.roll() > 0);
        var banked = new Quaterniond().rotateZ(.5);
        assertTrue(steering.sample(PilotControlStyle.BANKED_TURNS, zero, banked, 0, 0, true, false).roll() < 0);
        assertEquals(30, steering.sample(PilotControlStyle.BANKED_TURNS, zero, banked, 0, 30, true, false).roll());
        assertEquals(0, steering.sample(PilotControlStyle.BANKED_TURNS, zero, banked, 0, 0, false, false).roll());
        assertEquals(0, steering.sample(PilotControlStyle.BANKED_TURNS, zero,
                new Quaterniond().rotateX(Math.PI / 2), 0, 0, true, false).roll());
    }

    @Test
    void strafeClutchSeparatesTranslationFromRotation() {
        var mouse = new FighterMouse.Axes(-50, -60);
        var strafe = sample(PilotControlStyle.MOUSE_STRAFE, mouse, false);
        assertEquals(-60, strafe.left());
        assertEquals(50, strafe.up());
        assertEquals(0, strafe.pitch());
        assertEquals(0, strafe.yaw());
        var turn = sample(PilotControlStyle.MOUSE_STRAFE, mouse, true);
        assertEquals(0, turn.left());
        assertEquals(0, turn.up());
        assertEquals(-50, turn.pitch());
        assertEquals(-60, turn.yaw());
    }

    @Test
    void flickQueuesOnlyOneThirtyDegreeTurnUntilMouseIsQuiet() {
        steering.mouse(PilotControlStyle.FLICK_STEPS, 24, 0, 1, pose, false);
        for (int i = 0; i < 20; i++) {
            steering.mouse(PilotControlStyle.FLICK_STEPS, 24, 0, 1, pose, false);
            sample(PilotControlStyle.FLICK_STEPS, zero, false);
        }
        var arrived = new Quaterniond().rotateY(-Math.PI / 6);
        assertEquals(0, steering.sample(PilotControlStyle.FLICK_STEPS, zero, arrived, 0, 0, true, false).yaw());
        for (int i = 0; i < 3; i++) {
            sample(PilotControlStyle.FLICK_STEPS, zero, false);
        }
        steering.mouse(PilotControlStyle.FLICK_STEPS, 24, 0, 1, arrived, false);
        assertTrue(steering.sample(PilotControlStyle.FLICK_STEPS, zero, arrived, 0, 0, true, false).yaw() < 0);
    }

    @Test
    void courseIsPreviewOnlyUntilReleaseAndResetCancelsIt() {
        steering.mouse(PilotControlStyle.COURSE_CAST, 100, 0, 1, pose, true);
        assertEquals(0, sample(PilotControlStyle.COURSE_CAST, zero, true).yaw());
        assertTrue(steering.aimDirection().isPresent());
        assertTrue(sample(PilotControlStyle.COURSE_CAST, zero, false).yaw() < 0);
        steering.reset();
        assertEquals(0, sample(PilotControlStyle.COURSE_CAST, zero, false).yaw());
        steering.mouse(PilotControlStyle.COURSE_CAST, 100, 0, 1, pose, true);
        steering.reset();
        assertEquals(0, sample(PilotControlStyle.COURSE_CAST, zero, false).yaw());
    }

    @Test
    void invalidInputCannotArmOrPoisonAHeading() {
        for (var style : PilotControlStyle.values()) {
            if (style.id() < 7) {
                continue;
            }
            steering.reset();
            steering.mouse(style, Double.NaN, Double.POSITIVE_INFINITY, 1, pose, true);
            var axes = sample(style, zero, false);
            assertEquals(new ExperimentalSteering.Axes(0, 0, 0, 0, 0), axes, style.name());
        }
    }

    private ExperimentalSteering.Axes sample(PilotControlStyle style, FighterMouse.Axes mouse, boolean clutch) {
        return steering.sample(style, mouse, pose, 0, 0, true, clutch);
    }
}
