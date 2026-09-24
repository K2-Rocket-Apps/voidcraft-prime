package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.BlockCell;
import org.joml.Matrix4d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Position and forward direction must cross the ship-to-world boundary differently. */
class ViewscreenPoseTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    @DisplayName("a translated and rotated hull camera transforms its local eye and axis")
    void transformsCellCentreAsPositionAndFacingAsDirection() {
        Matrix4d shipToWorld = new Matrix4d()
                .translation(10.0, 20.0, 30.0)
                .rotateY(Math.PI / 2.0);

        ViewscreenPose pose = ViewscreenPose.from(
                shipToWorld, new BlockCell(1, 2, 3), ViewscreenPanel.Facing.NORTH);

        assertEquals(12.99, pose.eye().x(), EPSILON);
        assertEquals(22.5, pose.eye().y(), EPSILON);
        assertEquals(28.5, pose.eye().z(), EPSILON);
        assertEquals(-1.0, pose.forward().x(), EPSILON);
        assertEquals(0.0, pose.forward().y(), EPSILON);
        assertEquals(0.0, pose.forward().z(), EPSILON);
        assertEquals(0.0, pose.up().x(), EPSILON);
        assertEquals(1.0, pose.up().y(), EPSILON);
        assertEquals(0.0, pose.up().z(), EPSILON);
    }

    @Test
    @DisplayName("a hull roll carries the exterior camera up axis")
    void retainsHullRoll() {
        ViewscreenPose pose = ViewscreenPose.from(
                new Matrix4d().rotateZ(Math.PI / 2.0),
                new BlockCell(0, 0, 0),
                ViewscreenPanel.Facing.SOUTH);

        assertEquals(-1.0, pose.up().x(), EPSILON);
        assertEquals(0.0, pose.up().y(), EPSILON);
        assertEquals(0.0, pose.up().z(), EPSILON);
    }
}
