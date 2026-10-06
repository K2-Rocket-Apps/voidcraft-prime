package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.Test;

/**
 * Pitch and roll as a scenario judges a rest by them (Issue #340): the same two angles
 * {@code /voidcraftdev inspect flight} prints on its line 9, and the one tolerance a level capital hull is held to.
 */
class RestPoseTest {

    private static ShipFrame framed(Rotation rotation) {
        return new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(0, 0, 0), new WorldPoint(10, 70, -20), rotation,
                1.0);
    }

    @Test
    void aShipWithNoRotationIsLevel() {
        RestPose pose = RestPose.of(framed(Rotation.IDENTITY));
        assertEquals(0.0, pose.pitchDegrees(), 1e-9);
        assertEquals(0.0, pose.rollDegrees(), 1e-9);
        assertTrue(pose.isLevel());
    }

    @Test
    void theBowRaisedIsPositivePitchAndThePortSideRaisedIsPositiveRoll() {
        // A right-handed turn about the ship's port axis (+x) takes the bow (+z) toward -y: nose down.
        RestPose noseDown = RestPose.of(framed(Rotation.ofAxisAngle(1, 0, 0, Math.toRadians(7.18))));
        assertEquals(-7.18, noseDown.pitchDegrees(), 1e-6);
        assertEquals(0.0, noseDown.rollDegrees(), 1e-6);
        RestPose noseUp = RestPose.of(framed(Rotation.ofAxisAngle(1, 0, 0, Math.toRadians(-3.0))));
        assertEquals(3.0, noseUp.pitchDegrees(), 1e-6);
        // A right-handed turn about the bow axis (+z) takes port (+x) toward +y: port side up.
        RestPose portUp = RestPose.of(framed(Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(2.5))));
        assertEquals(2.5, portUp.rollDegrees(), 1e-6);
        assertEquals(0.0, portUp.pitchDegrees(), 1e-6);
    }

    @Test
    void aTurnAboutTheVerticalChangesNeitherAngle() {
        RestPose yawed = RestPose.of(framed(Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(90))));
        assertEquals(0.0, yawed.pitchDegrees(), 1e-9);
        assertEquals(0.0, yawed.rollDegrees(), 1e-9);
    }

    @Test
    void theToleranceIsOneDegreeOfPitchOrRollAndNoMore() {
        assertTrue(new RestPose(1.0, -1.0).isLevel(), "at the tolerance is level");
        assertFalse(new RestPose(1.01, 0.0).isLevel());
        assertFalse(new RestPose(0.0, -1.01).isLevel());
        assertEquals(1.0, RestPose.LEVEL_TOLERANCE_DEGREES);
        assertEquals(2.0, new RestPose(-2.0, 1.5).tiltDegrees(), 1e-12, "the larger of the two");
        // The Tempest's -7.18 degrees of pitch (Issue #340) is far outside; her measured 0.2 to 0.4 is far inside.
        assertFalse(new RestPose(-7.18, -7.21).isLevel());
        assertTrue(new RestPose(-0.40, 0.09).isLevel());
    }

    @Test
    void aPoseIsFiniteOrNothing() {
        assertThrows(IllegalArgumentException.class, () -> new RestPose(Double.NaN, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new RestPose(0.0, Double.POSITIVE_INFINITY));
    }

    @Test
    void itPrintsAsTheInspectLinePrintsIt() {
        assertEquals("pitch -0.20, roll +0.00 deg", new RestPose(-0.2, 0.0).toString());
    }
}
