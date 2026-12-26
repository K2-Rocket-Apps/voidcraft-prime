package dev.voidcraft.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** A walker in a ship's frame against rock that is not turned the way she is. */
class ShipSpaceObstaclesTest {

    private static final double SHIPYARD = 12_000_000;

    /** A block of the world whose centre is at this place in her frame, with her turned about her up and her nose. */
    private static ShipSpaceObstacles.Box rock(double x, double y, double z, double yaw, double pitch) {
        Matrix4d toShip = new Matrix4d().translate(SHIPYARD + x, y, SHIPYARD + z).rotateY(Math.toRadians(yaw))
                .rotateX(Math.toRadians(pitch));
        return ShipSpaceObstacles.Box.seenFrom(toShip, new Vector3d(-0.5), new Vector3d(0.5));
    }

    /** A player: 0.6 wide and 1.8 tall, by the feet. */
    private static ShipSpaceObstacles.Body player(double x, double y, double z) {
        return new ShipSpaceObstacles.Body(new Vector3d(SHIPYARD + x, y + 0.9, SHIPYARD + z),
                new Vector3d(0.3, 0.9, 0.3));
    }

    @Test
    void aWalkerIsStoppedByARockAndNotByWhatIsBeyondTheirStep() {
        ShipSpaceObstacles rocks = new ShipSpaceObstacles(List.of(rock(2, 0.5, 0, 0, 0)));
        ShipSpaceObstacles.Step step = rocks.slide(player(0, 0, 0), new Vector3d(3, 0, 0));
        assertTrue(step.hit());
        assertFalse(step.standing());
        assertEquals(1.2, step.moved().x(), 1e-4);
        assertFalse(rocks.slide(player(0, 0, 0), new Vector3d(1, 0, 0)).hit());
        assertFalse(rocks.slide(player(0, 0, 0), new Vector3d(-3, 0, 0)).hit());
    }

    @Test
    void theySlideAlongAFaceTurnedThirtyDegrees() {
        Matrix4d turned = new Matrix4d().translate(SHIPYARD + 3, 1, SHIPYARD).rotateY(Math.toRadians(30));
        ShipSpaceObstacles rocks = new ShipSpaceObstacles(List.of(ShipSpaceObstacles.Box.seenFrom(turned,
                new Vector3d(-0.5, -1, -4), new Vector3d(0.5, 1, 4))));
        ShipSpaceObstacles.Body body = player(0, 0, 0);
        double x = 0;
        double z = 0;
        for (int tick = 0; tick < 60; tick++) {
            ShipSpaceObstacles.Step step = rocks.slide(body, new Vector3d(0.1, 0, 0));
            body = body.moved(step.moved());
            x += step.moved().x();
            z += step.moved().z();
            assertTrue(rocks.clear(body), "never inside, tick " + tick);
        }
        assertTrue(x < 5.9, "held back " + x);
        assertTrue(Math.abs(z) > 1, "and turned aside " + z);
    }

    @Test
    void theyStandOnARockWithoutSlidingAndWalkAcrossItsSeams() {
        ShipSpaceObstacles rocks = new ShipSpaceObstacles(List.of(rock(0, -0.5, 0, 0, 0), rock(1, -0.5, 0, 0, 0),
                rock(2, -0.5, 0, 0, 0)));
        ShipSpaceObstacles.Body body = player(0, 0.2, 0);
        for (int tick = 0; tick < 5; tick++) {
            body = body.moved(rocks.slide(body, new Vector3d(0, -0.1, 0)).moved());
        }
        assertEquals(0.9, body.centre().y(), 1e-4);
        for (int tick = 0; tick < 10; tick++) {
            ShipSpaceObstacles.Step step = rocks.slide(body, new Vector3d(0.2, -0.08, 0));
            assertTrue(step.standing());
            assertEquals(0.2, step.moved().x(), 1e-9, "a seam must not catch their feet");
            body = body.moved(step.moved());
        }
    }

    @Test
    void aGentleSlopeIsAFloorAndASteepOneIsAWall() {
        ShipSpaceObstacles gentle = new ShipSpaceObstacles(List.of(rock(0, -0.6, 0, 0, 20)));
        ShipSpaceObstacles.Body body = player(0, 0.3, 0);
        for (int tick = 0; tick < 20; tick++) {
            body = body.moved(gentle.slide(body, new Vector3d(0, -0.08, 0)).moved());
        }
        ShipSpaceObstacles.Step still = gentle.slide(body, new Vector3d(0, -0.08, 0));
        assertTrue(still.standing());
        assertEquals(0, still.moved().length(), 1e-4, "nobody slides off a slope they stand on");

        Matrix4d steep = new Matrix4d().translate(SHIPYARD, 0, SHIPYARD + 3).rotateX(Math.toRadians(-60));
        ShipSpaceObstacles wall = new ShipSpaceObstacles(List.of(ShipSpaceObstacles.Box.seenFrom(steep,
                new Vector3d(-5, -0.5, -5), new Vector3d(5, 0.5, 5))));
        ShipSpaceObstacles.Body climber = player(0, 0, 0);
        double climbed = 0;
        for (int tick = 0; tick < 60; tick++) {
            ShipSpaceObstacles.Step step = wall.slide(climber, new Vector3d(0, 0, 0.2));
            climber = climber.moved(step.moved());
            climbed += step.moved().y();
        }
        assertEquals(0, climbed, 1e-3, "nobody walks up a cliff");
    }

    @Test
    void whatSheCarriedThemIntoLetsThemMoveAndPushesThemOut() {
        ShipSpaceObstacles rocks = new ShipSpaceObstacles(List.of(rock(0.7, 0.5, 0, 0, 0)));
        ShipSpaceObstacles.Body body = player(0, 0, 0);
        assertFalse(rocks.clear(body));
        assertFalse(rocks.slide(body, new Vector3d(0, 0, 0.2)).hit(), "vanilla never traps a body already inside");
        Vector3d push = rocks.pushOut(body, 0.5);
        assertEquals(-0.1, push.x(), 1e-3);
        assertTrue(rocks.clear(body.moved(push)));
        assertEquals(0.05, rocks.pushOut(body, 0.05).length(), 1e-9);
    }
}
