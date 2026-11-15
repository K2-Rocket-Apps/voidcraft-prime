package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.joml.Matrix4d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The decomposition from a ship-to-world render transform to heading, pitch, and roll. */
class ShipAttitudeTest {

    private static final double TOLERANCE_DEGREES = 1e-9;

    @Test
    @DisplayName("an unrotated transform reads level, on heading zero")
    void identityIsLevel() {
        ShipAttitude attitude = ShipAttitude.fromShipToWorld(new Matrix4d());
        assertEquals(0.0, attitude.headingDegrees(), TOLERANCE_DEGREES);
        assertEquals(0.0, attitude.pitchDegrees(), TOLERANCE_DEGREES);
        assertEquals(0.0, attitude.rollDegrees(), TOLERANCE_DEGREES);
    }

    @Test
    @DisplayName("a level 90-degree turn changes only heading, which rises on a turn to starboard")
    void yawChangesOnlyHeading() {
        // A positive rotation about +Y swings the bow toward +X, port: a left turn, so 270 like a compass.
        ShipAttitude attitude = ShipAttitude.fromShipToWorld(new Matrix4d().rotateY(Math.toRadians(90)));
        assertEquals(270.0, attitude.headingDegrees(), 1e-6);
        assertEquals(90.0, ShipAttitude.fromShipToWorld(new Matrix4d().rotateY(Math.toRadians(-90)))
                .headingDegrees(), 1e-6, "a quarter turn to starboard reads 90");
        assertEquals(0.0, attitude.pitchDegrees(), 1e-6);
        assertEquals(0.0, attitude.rollDegrees(), 1e-6);
    }

    @Test
    @DisplayName("a level pitch changes only pitch")
    void pitchChangesOnlyPitch() {
        ShipAttitude attitude = ShipAttitude.fromShipToWorld(new Matrix4d().rotateX(Math.toRadians(30)));
        assertEquals(0.0, attitude.headingDegrees(), 1e-6);
        assertEquals(-30.0, attitude.pitchDegrees(), 1e-6);
        assertEquals(0.0, attitude.rollDegrees(), 1e-6);
    }

    @Test
    @DisplayName("a level bank changes only roll")
    void rollChangesOnlyRoll() {
        ShipAttitude attitude = ShipAttitude.fromShipToWorld(new Matrix4d().rotateZ(Math.toRadians(40)));
        assertEquals(0.0, attitude.headingDegrees(), 1e-6);
        assertEquals(0.0, attitude.pitchDegrees(), 1e-6);
        assertEquals(40.0, attitude.rollDegrees(), 1e-6);
    }

    @Test
    @DisplayName("translation does not affect attitude: only the rotation is read")
    void translationIsIgnored() {
        ShipAttitude rotatedOnly = ShipAttitude.fromShipToWorld(new Matrix4d().rotateY(Math.toRadians(35)));
        ShipAttitude translatedAndRotated = ShipAttitude.fromShipToWorld(
                new Matrix4d().translate(1000, -500, 2500).rotateY(Math.toRadians(35)));
        assertEquals(rotatedOnly.headingDegrees(), translatedAndRotated.headingDegrees(), 1e-6);
        assertEquals(rotatedOnly.pitchDegrees(), translatedAndRotated.pitchDegrees(), 1e-6);
        assertEquals(rotatedOnly.rollDegrees(), translatedAndRotated.rollDegrees(), 1e-6);
    }

    @Test
    @DisplayName("pointing straight up has no meaningful roll reference, and does not throw")
    void gimbalNoseStraightUpDoesNotThrow() {
        ShipAttitude attitude = ShipAttitude.fromShipToWorld(new Matrix4d().rotateX(Math.toRadians(-90)));
        assertEquals(90.0, attitude.pitchDegrees(), 1e-6);
        assertEquals(0.0, attitude.rollDegrees(), 1e-6);
    }

    @Test
    @DisplayName("a null transform is refused")
    void nullTransformRefused() {
        assertThrows(NullPointerException.class, () -> ShipAttitude.fromShipToWorld(null));
    }

    @Test
    @DisplayName("heading, pitch, and roll are each refused outside their declared range")
    void constructionValidation() {
        assertThrows(IllegalArgumentException.class, () -> new ShipAttitude(360.0, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new ShipAttitude(-0.1, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new ShipAttitude(0.0, 90.1, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new ShipAttitude(0.0, -90.1, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new ShipAttitude(0.0, 0.0, -180.0));
        assertThrows(IllegalArgumentException.class, () -> new ShipAttitude(0.0, 0.0, 180.1));
    }

    @Test
    @DisplayName("a bow infinitesimally toward +X wraps to heading 0, never 360")
    void tinyPortYawDoesNotReportHeading360() {
        // Positive Y rotation swings the bow toward +X; at 1e-16 rad atan2 wraps to exactly 360.0.
        ShipAttitude attitude = ShipAttitude.fromShipToWorld(new Matrix4d().rotateY(1e-16));
        assertEquals(0.0, attitude.headingDegrees(), TOLERANCE_DEGREES);
        assertEquals(0.0, attitude.pitchDegrees(), TOLERANCE_DEGREES);
        assertEquals(0.0, attitude.rollDegrees(), TOLERANCE_DEGREES);
    }
}
