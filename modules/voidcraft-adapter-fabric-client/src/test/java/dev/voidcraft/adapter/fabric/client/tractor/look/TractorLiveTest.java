package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.ModelPoint;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** The film's camera as the viewscreens' cameras are given: the same place, the same way, the same lean. */
class TractorLiveTest {

    private static ViewscreenPose pose(Vector3d eye, Vector3d at, double roll) {
        return TractorLive.pose(new TractorShots.View(eye, at, roll, 40.0));
    }

    @Test
    void itLooksWhereTheShotLooks() {
        ViewscreenPose pose = pose(new Vector3d(10.0, 20.0, 30.0), new Vector3d(10.0, 20.0, 80.0), 0.0);
        assertEquals(10.0, pose.eye().x(), 1e-9);
        assertEquals(20.0, pose.eye().y(), 1e-9);
        assertEquals(30.0, pose.eye().z(), 1e-9);
        assertEquals(1.0, pose.forward().z(), 1e-9);
        assertEquals(1.0, pose.up().y(), 1e-9);
    }

    @Test
    void itsTopLeansToItsRightAsTheGamesOwnCameraDoes() {
        // Looking south, west is on the right.
        ViewscreenPose pose = pose(new Vector3d(), new Vector3d(0.0, 0.0, 9.0), 0.1);
        assertEquals(-Math.sin(0.1), pose.up().x(), 1e-9);
        assertEquals(Math.cos(0.1), pose.up().y(), 1e-9);
    }

    @Test
    void itHasAnUprightEvenStraightDownAndItsAxesAreAlwaysSquare() {
        for (Vector3d at : new Vector3d[] {new Vector3d(0.0, -9.0, 0.0), new Vector3d(0.0, 9.0, 0.0),
            new Vector3d(3.0, -7.0, 1.0), new Vector3d(-300.0, 4.0, 270.0), new Vector3d(1e-9, -9.0, 0.0)}) {
            for (double roll : new double[] {0.0, -0.06, 0.3}) {
                ViewscreenPose pose = pose(new Vector3d(), at, roll);
                assertEquals(1.0, pose.forward().length(), 1e-9);
                assertEquals(1.0, pose.up().length(), 1e-9);
                assertTrue(Math.abs(pose.forward().dot(pose.up())) < 1e-9, at.toString());
            }
        }
    }

    @Test
    void itFollowsTheShipsTheConsoleAskedForFromTheChargeOnAndNoOthers() {
        ModelPoint lead = new ModelPoint(1.5, 2.5, 3.5);
        TractorLive.beat(TractorReel.Beat.CHARGE, 7L, lead, 8L);
        assertFalse(TractorLive.film().about(7L, 8L), "nobody asked");
        assertFalse(TractorLive.ask(7L, 8L, 320, 180), "nothing taken yet");
        TractorLive.beat(TractorReel.Beat.CHARGE, 9L, lead, 8L);
        assertFalse(TractorLive.film().about(9L, 8L), "another ship's emitters");
        TractorLive.beat(TractorReel.Beat.CHARGE, 7L, lead, 8L);
        assertTrue(TractorLive.film().about(7L, 8L), "there is no beam yet, and it has begun");
        assertFalse(TractorLive.ask(7L, 10L, 320, 180));
        TractorLive.beat(TractorReel.Beat.LATCH, 7L, lead, 8L);
        assertFalse(TractorLive.film().about(7L, 10L), "the console has moved on, and that was the other beam");
        TractorLive.beat(TractorReel.Beat.CHARGE, 7L, lead, 10L);
        assertTrue(TractorLive.film().about(7L, 10L));
        TractorLive.leave();
        double told = TractorLive.film().told();
        TractorLive.beat(TractorReel.Beat.LATCH, 7L, lead, 10L);
        assertEquals(told, TractorLive.film().told(), "the console was left");
    }
}
