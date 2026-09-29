package dev.voidcraft.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

/**
 * ADR-0079's ship-space geometry: that someone standing in a ship's artificial gravity stands
 * along the ship's up, looks where the ship's frame says, and walks in the ship's frame, at any
 * attitude.
 */
class ShipSpaceMotionTest {

    private static final double EPSILON = 1.0e-9;

    /** A ship far out in the shipyard, rolled about her keel (+Z is aft in Voidcraft). */
    private static Matrix4d rolled(double degrees) {
        return new Matrix4d()
                .translate(120, 90, -40)
                .rotate(new Quaterniond().rotateZ(Math.toRadians(degrees)))
                .translate(28_000_000, -64, 12_000);
    }

    private static void assertVector(Vector3dc expected, Vector3dc actual) {
        assertEquals(expected.x(), actual.x(), 1.0e-6, "x");
        assertEquals(expected.y(), actual.y(), 1.0e-6, "y");
        assertEquals(expected.z(), actual.z(), 1.0e-6, "z");
    }

    @Test
    void aPointGoesToTheWorldAndBackUnchanged() {
        for (double roll : new double[] {0, 30, 90, 135, -170}) {
            Matrix4d ship = rolled(roll);
            Vector3d local = new Vector3d(28_000_003.25, -60.5, 12_010.75);

            assertVector(local, ShipSpaceMotion.toLocalPoint(ship, ShipSpaceMotion.toWorldPoint(ship, local)));
        }
    }

    @Test
    void theEyeIsAlongTheShipsUpWhateverHerRoll() {
        Vector3d feet = new Vector3d(28_000_001, -63, 12_002);
        for (double roll : new double[] {0, 30, 90, -90, 180}) {
            Matrix4d ship = rolled(roll);
            Vector3d eye = ShipSpaceMotion.eye(ship, feet, 1.62);
            Vector3d worldFeet = ShipSpaceMotion.toWorldPoint(ship, feet);

            Vector3d offset = eye.sub(worldFeet, new Vector3d());
            assertEquals(1.62, offset.length(), EPSILON);
            assertVector(ShipSpaceMotion.up(ship).mul(1.62), offset);
        }
    }

    @Test
    void atNinetyDegreesOfRollTheShipsUpIsTheWorldsSideways() {
        Vector3d up = ShipSpaceMotion.up(rolled(90));

        // Rolling +90 about +Z carries +Y to -X: the deck's "up" now points west, so the field has
        // to pull the crew east, toward the deck, not down past it.
        assertVector(new Vector3d(-1, 0, 0), up);
    }

    @Test
    void aLocalLookSurvivesTheRoundTripThroughTheWorld() {
        Matrix4d ship = rolled(40);
        for (double yaw : new double[] {0, 45, 90, -135, 179}) {
            for (double pitch : new double[] {-60, 0, 30, 80}) {
                ShipSpaceMotion.YawPitch local = new ShipSpaceMotion.YawPitch(yaw, pitch);
                ShipSpaceMotion.YawPitch back = ShipSpaceMotion.toLocal(ship, ShipSpaceMotion.toWorld(ship, local));

                assertEquals(0.0, ShipSpaceMotion.unwrapNear(yaw, back.yawDegrees()) - yaw, 1.0e-6);
                assertEquals(pitch, back.pitchDegrees(), 1.0e-6);
            }
        }
    }

    @Test
    void theCameraLooksWhereTheWorldLookSaysAndIsUprightOnTheDeck() {
        Matrix4d ship = rolled(90);
        ShipSpaceMotion.YawPitch local = new ShipSpaceMotion.YawPitch(30, 20);
        Quaterniond camera = ShipSpaceMotion.cameraRotation(ship, local);

        Vector3d forward = camera.transform(new Vector3d(0, 0, 1));
        Vector3d worldLook = ShipSpaceMotion.look(ShipSpaceMotion.toWorld(ship, local).yawDegrees(),
                ShipSpaceMotion.toWorld(ship, local).pitchDegrees());
        // Minecraft's camera looks along its rotated +Z with yaw negated; compare against the look
        // vector with the same convention.
        Vector3d expectedForward = ship.transformDirection(
                new Quaterniond().rotateY(Math.toRadians(-30)).rotateX(Math.toRadians(20))
                        .transform(new Vector3d(0, 0, 1)), new Vector3d()).normalize();
        assertVector(expectedForward, forward);

        // With no pitch, the camera's up is the ship's up: standing upright on a rolled deck.
        Quaterniond level = ShipSpaceMotion.cameraRotation(ship, new ShipSpaceMotion.YawPitch(30, 0));
        assertVector(ShipSpaceMotion.up(ship), level.transform(new Vector3d(0, 1, 0)));
        // And the entity's world look (what rays and the server's reach use) is where the camera looks.
        assertVector(forward, worldLook);
    }

    @Test
    void walkingInputMatchesMinecraftsOwnImpulse() {
        // Forward at yaw 0 is +Z; at yaw 90 it is -X, exactly as Entity.getInputVector turns it.
        assertVector(new Vector3d(0, 0, 0.1), ShipSpaceMotion.inputVector(0, 1, 0.1, 0));
        assertVector(new Vector3d(-0.1, 0, 0), ShipSpaceMotion.inputVector(0, 1, 0.1, 90));
        // Diagonal input is normalised before it is scaled.
        Vector3d diagonal = ShipSpaceMotion.inputVector(1, 1, 0.1, 0);
        assertEquals(0.1, diagonal.length(), EPSILON);
        assertVector(new Vector3d(), ShipSpaceMotion.inputVector(0, 0, 0.1, 37));
    }

    @Test
    void unwrappingKeepsAnInterpolationOnTheShortWayRound() {
        assertEquals(361.0, ShipSpaceMotion.unwrapNear(359.0, 1.0), EPSILON);
        assertEquals(-179.0, ShipSpaceMotion.unwrapNear(-170.0, 181.0), EPSILON);
        assertEquals(45.0, ShipSpaceMotion.unwrapNear(40.0, 45.0), EPSILON);
    }

    @Test
    void aHeldPlayerWalksAndSprintsAtVanillaSpeedOnAPlainDeck() {
        // Vanilla walks at 4.317 m/s and sprints at 5.612 m/s on stone (friction 0.6); a held player
        // must match, not walk a third faster. Steady state: the impulse (0.98 of full input) over what a
        // tick loses to damping.
        double slip = 0.6;
        double keep = slip * ShipSpaceMotion.GROUND_DAMPING;
        double walk = 0.98 * ShipSpaceMotion.groundImpulse(0.1, slip) / (1.0 - keep);
        double sprint = 0.98 * ShipSpaceMotion.groundImpulse(0.13, slip) / (1.0 - keep);
        assertEquals(4.317, walk * 20.0, 0.01);
        assertEquals(5.612, sprint * 20.0, 0.01);
    }
}
