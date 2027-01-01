package dev.voidcraft.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

/** Somebody on a ship's flat deck beside a rock turned another way, walking and jumping as a held player does. */
class ShipSpaceFootingTest {

    private static final double STEP_HEIGHT = 0.6;

    /** A rock of whole blocks, one and a half above the deck and four ahead, turned as it was found to trap people. */
    private record Rock(Quaterniond turn, Vector3d trapped, String cells) {

        List<ShipSpaceObstacles.Box> boxes() {
            Matrix4d placed = new Matrix4d().translate(0, 1.5, 4).rotate(turn);
            List<ShipSpaceObstacles.Box> boxes = new ArrayList<>();
            for (String cell : cells.split(" ")) {
                String[] at = cell.split(",");
                Matrix4d block = new Matrix4d(placed).translate(Integer.parseInt(at[0]) - 0.5,
                        Integer.parseInt(at[1]) - 0.5, Integer.parseInt(at[2]) - 0.5);
                boxes.add(ShipSpaceObstacles.Box.seenFrom(block, new Vector3d(), new Vector3d(1)));
            }
            return boxes;
        }
    }

    private static final List<Rock> NOTCHES = List.of(
            new Rock(new Quaterniond(0.401334542663, -0.447603446586, -0.161530861329, 0.782617096867),
                    new Vector3d(-0.61445, 1.08672, 2.04358),
                    "-1,-1,-1 -1,-1,1 -1,0,-1 -1,0,0 -1,0,1 -1,1,0 -1,1,1 0,-1,-1 0,-1,0 0,-1,1 0,0,-1 0,0,0 0,0,1"
                            + " 0,1,0 0,1,1 1,-1,-1 1,-1,0 1,-1,1 1,0,-1 1,0,1 1,1,-1 1,1,0 1,1,1"),
            new Rock(new Quaterniond(-0.337199122712, -0.565361300000, 0.573161232262, 0.488005690475),
                    new Vector3d(0.05011, 0.18250, 2.53934),
                    "-1,-1,-1 -1,-1,0 -1,-1,1 -1,0,-1 -1,0,0 -1,0,1 -1,1,-1 -1,1,1 0,-1,-1 0,-1,0 0,0,-1 0,0,0 0,0,1"
                            + " 1,-1,0 1,-1,1 1,0,0 1,0,1 1,1,-1 1,1,0 1,1,1"),
            new Rock(new Quaterniond(0.679855625262, 0.018685041109, 0.637516337495, 0.361967011571),
                    new Vector3d(-0.10969, 0.60565, 2.54609),
                    "-1,-1,1 -1,0,-1 -1,0,1 -1,1,-1 -1,1,0 -1,1,1 0,-1,0 0,0,0 0,0,1 0,1,-1 0,1,1 1,-1,-1 1,-1,0"
                            + " 1,-1,1 1,0,-1 1,0,0 1,0,1 1,1,-1"));

    /** A player on a deck whose top is at height zero, moved as {@code CrewGravityClient} moves the held one. */
    private static final class Walker {
        private final ShipSpaceObstacles rock;
        private final Vector3d feet;
        private final Vector3d velocity = new Vector3d();
        private boolean standing;

        Walker(List<ShipSpaceObstacles.Box> rock, Vector3dc feet) {
            this.rock = new ShipSpaceObstacles(rock);
            this.feet = new Vector3d(feet);
        }

        private ShipSpaceObstacles.Body body() {
            return new ShipSpaceObstacles.Body(new Vector3d(feet).add(0, 0.9, 0), new Vector3d(0.3, 0.9, 0.3));
        }

        private Vector3dc onDeck(Vector3dc from, Vector3dc wanted) {
            double height = feet.y + from.y();
            return height >= 0 && height + wanted.y() < 0 ? new Vector3d(wanted.x(), -height, wanted.z()) : wanted;
        }

        void tick(double yaw, boolean walk, boolean jump) {
            double push = walk ? (standing ? 0.1 : 0.02) * 0.98 : 0;
            velocity.add(push * Math.sin(yaw), 0, push * Math.cos(yaw));
            if (jump && standing) {
                velocity.y = 0.42;
            }
            Vector3d wanted = new Vector3d(velocity);
            ShipSpaceFooting.Moved moved = new ShipSpaceFooting((from, by, stood) -> onDeck(from, by), rock,
                    STEP_HEIGHT).move(body(), wanted, standing);
            feet.add(moved.step());
            Vector3d back = new Vector3d(moved.step()).sub(wanted);
            back.y = 0;
            if (moved.turnedAside() && back.lengthSquared() > 1e-6) {
                back.normalize();
                velocity.fma(-back.dot(velocity), back);
            }
            if (moved.step().y() != wanted.y) {
                velocity.y = 0;
            }
            velocity.y = (velocity.y - 0.08) * 0.98;
            velocity.mul(standing ? 0.546 : 0.91, 1, standing ? 0.546 : 0.91);
            standing = moved.grounded();
        }
    }

    @Test
    void jumpingPastAShortLipDoesNotLandOnIt() {
        Walker walker = new Walker(List.of(ShipSpaceObstacles.Box.seenFrom(new Matrix4d(),
                new Vector3d(0.31, 0, -0.5), new Vector3d(1.31, 0.125, 0.5))), new Vector3d());
        ShipSpaceFooting.Moved moved = new ShipSpaceFooting((from, by, stood) -> walker.onDeck(from, by),
                walker.rock, STEP_HEIGHT).move(walker.body(), new Vector3d(0.2, 0.42, 0), true);
        assertFalse(moved.grounded());
        assertEquals(0.42, moved.step().y(), 1e-5);
    }

    @Test
    void somebodyWedgedInANotchStandsThere() {
        for (Rock notch : NOTCHES) {
            Walker walker = new Walker(notch.boxes(), notch.trapped());
            for (int tick = 0; tick < 20; tick++) {
                walker.tick(0, false, false);
            }
            assertTrue(walker.standing || walker.feet.distance(notch.trapped()) > 0.5,
                    "hangs in the air at " + walker.feet);
        }
    }

    @Test
    void somebodyWedgedInANotchCanLeaveIt() {
        for (Rock notch : NOTCHES) {
            double furthest = 0;
            for (int way = 0; way < 16; way++) {
                Walker walker = new Walker(notch.boxes(), notch.trapped());
                for (int tick = 0; tick < 60; tick++) {
                    walker.tick(way * Math.PI / 4, true, way >= 8);
                }
                furthest = Math.max(furthest, walker.feet.distance(notch.trapped()));
            }
            assertTrue(furthest > 1.5, "trapped at " + notch.trapped() + ", at most " + furthest + " away");
        }
    }

    @Test
    void aSteepSlopeAloneIsStillNoPlaceToStand() {
        Matrix4d leaning = new Matrix4d().translate(0, -1, 0).rotateX(Math.toRadians(60));
        Walker walker = new Walker(List.of(ShipSpaceObstacles.Box.seenFrom(leaning, new Vector3d(-5, -1, -5),
                new Vector3d(5, 0, 5))), new Vector3d(0, 3, 0));
        for (int tick = 0; tick < 40 && walker.feet.y > 0; tick++) {
            walker.tick(0, false, true);
            assertFalse(walker.standing && walker.feet.y > 0, "stands on a 60 degree slope at " + walker.feet);
        }
        assertEquals(0, walker.feet.y, 1e-3, "slid down to the deck");
    }

    @Test
    void withNothingAboutTheDeckAloneAnswers() {
        ShipSpaceFooting.Moved moved = new ShipSpaceFooting((from, wanted, stood) -> new Vector3d(wanted.x(), 0, 0),
                ShipSpaceObstacles.NONE, STEP_HEIGHT).move(new ShipSpaceObstacles.Body(new Vector3d(0, 0.9, 0),
                        new Vector3d(0.3, 0.9, 0.3)), new Vector3d(0.1, -0.0784, 0.1), true);
        assertEquals(new Vector3d(0.1, 0, 0), moved.step());
        assertTrue(moved.grounded());
        assertFalse(moved.turnedAside());
    }
}
