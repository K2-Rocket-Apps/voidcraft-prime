package dev.voidcraft.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class SwivelNozzleMotionTest {

    private static final Vector3d PORT = new Vector3d(-1.0, 0.0, 0.0);
    private static final Vector3d STERN = new Vector3d(0.0, 0.0, -1.0);
    private static final Vector3d AFT = new Vector3d(0.0, 0.0, -1.0);
    private static final double FRAME = 1.0 / 60.0;

    private final SwivelNozzleMotion motion = new SwivelNozzleMotion();

    @Test
    void aNozzleTurnsSmoothlyToWhereTheServerSaysItBlows() {
        Vector3d ahead = new Vector3d(-0.1, 0.0, 1.0).normalize();
        Vector3d last = new Vector3d(motion.pose(1L, PORT, 0.0).exhaust());
        assertEquals(0.0, last.angle(AFT), 1.0e-9, "a side pod rests blowing aft");
        double now = 0.0;
        for (int frame = 0; frame < 90; frame++) {
            now += FRAME;
            if (frame % 15 == 0) {
                motion.aim(1L, PORT, ahead, 0.8, now);
            }
            SwivelNozzleMotion.Pose pose = motion.pose(1L, PORT, now);
            assertTrue(Math.toDegrees(last.angle(pose.exhaust())) < 5.0, "it jumped");
            assertEquals(1.0, pose.exhaust().length(), 1.0e-9);
            assertEquals(0.0, pose.yoke().dot(PORT), 1.0e-9, "the yoke turns on the mount");
            last.set(pose.exhaust());
        }
        SwivelNozzleMotion.Pose there = motion.pose(1L, PORT, now);
        assertTrue(Math.toDegrees(there.exhaust().angle(ahead)) < 1.0, "it did not get there");
        assertEquals(0.8, there.open(), 0.02);
        assertTrue(there.heat() > 0.6);
        assertTrue(Math.abs(there.yoke().dot(new Vector3d(0.0, 1.0, 0.0))) > 0.99, "it tilts across its yoke");
    }

    @Test
    void aCutEngineShutsCoolsAndGoesBackToRest() {
        Vector3d down = new Vector3d(0.0, -1.0, 0.0);
        double now = 0.0;
        for (int frame = 0; frame < 120; frame++) {
            now += FRAME;
            motion.aim(1L, STERN, down, 1.0, now);
        }
        double cut = now;
        while (now < cut + 1.2) {
            now += FRAME;
            motion.pose(1L, STERN, now);
        }
        SwivelNozzleMotion.Pose waiting = motion.pose(1L, STERN, now);
        assertTrue(waiting.open() < 0.05, "its petals shut");
        assertTrue(waiting.heat() > 0.3, "its throat is still hot");
        assertEquals(0.0, waiting.exhaust().angle(down), 0.02, "it waits where it is");
        while (now < cut + 12.0) {
            now += FRAME;
            motion.pose(1L, STERN, now);
        }
        SwivelNozzleMotion.Pose rested = motion.pose(1L, STERN, now);
        assertEquals(0.0, rested.exhaust().angle(AFT), 0.02);
        assertTrue(rested.heat() < 0.05 && rested.degreesPerSecond() < 1.0);
    }

    @Test
    void whatNobodyAsksAboutIsForgotten() {
        motion.aim(1L, PORT, new Vector3d(0.0, 1.0, 0.0), 1.0, 0.0);
        motion.pose(1L, PORT, 0.5);
        int[] turning = {0};
        motion.forEachTurning((cell, rate) -> turning[0]++);
        assertEquals(1, turning[0]);
        motion.forget(60.0);
        motion.forEachTurning((cell, rate) -> turning[0]++);
        assertEquals(1, turning[0], "it was kept");
    }
}
