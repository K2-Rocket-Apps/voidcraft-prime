package dev.voidcraft.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class HeldPlayerModelPointTest {

    @Test
    void heldEquipmentOriginFollowsRenderedFeetDeckUpAndCrouchRatherThanTheWorldBase() {
        Vector3d feet = new Vector3d(100, 240, -300);
        for (double roll : new double[] {0, 90, 180}) {
            Quaterniond ship = new Quaterniond().rotateX(.7).rotateZ(Math.toRadians(roll));
            Vector3d root = ShipSpaceMotion.playerModelPoint(feet, ship, 0, new Vector3d(0, 1.501, 0), 0);
            assertEquals(0, feet.distance(root), 1e-9);
            Vector3d shoulder = ShipSpaceMotion.playerModelPoint(feet, ship, 0, new Vector3d(0, .501, 0), 0);
            Vector3d expected = ship.transform(new Vector3d(0, .9375, 0)).add(feet);
            assertEquals(0, expected.distance(shoulder), 1e-9);
            Vector3d crouched = ShipSpaceMotion.playerModelPoint(feet, ship, 0, new Vector3d(0, .501, 0), -.125);
            assertEquals(0, ship.transform(new Vector3d(0, -.125, 0)).add(shoulder).distance(crouched), 1e-9);
        }
    }

    @Test
    void rightHandModelPointTurnsWithLocalBodyYawBeforeTheShipRotation() {
        Vector3d feet = new Vector3d(15, 200, 30);
        Quaterniond ship = new Quaterniond().rotateZ(Math.PI);
        Vector3d right = ShipSpaceMotion.playerModelPoint(feet, ship, 0, new Vector3d(1, 1.501, 0), 0);
        assertEquals(0, ship.transform(new Vector3d(.9375, 0, 0)).add(feet).distance(right), 1e-9);
        Vector3d turned = ShipSpaceMotion.playerModelPoint(feet, ship, 90, new Vector3d(1, 1.501, 0), 0);
        assertEquals(0, ship.transform(new Vector3d(0, 0, .9375)).add(feet).distance(turned), 1e-9);
    }
}
