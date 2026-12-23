package dev.voidcraft.client.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.graphics.TerrainLodSettings;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FarPlaneTest {

    /** As far as the corridor of a warp is from the ships left behind at Sol. */
    private static final float ACROSS_A_JUMP = 7_890_893;

    @Test
    @DisplayName("with a ship held on the other side of a jump, the bridge round the player is still in view")
    void theBridgeIsStillInView() {
        FrustumIntersection view = view(ACROSS_A_JUMP);
        assertTrue(view.testAab(-4, -2, -14, 4, 2, -6), "the wall ahead");
        assertTrue(view.testAab(-60, -10, -90, 60, 40, -40), "the hull ahead");
        assertFalse(view.testAab(-4, -2, 6, 4, 2, 14), "what is behind is still behind");
    }

    @Test
    @DisplayName("a far plane any ship can be seen at is left alone")
    void anOrdinaryFarPlaneStays() {
        for (float far : new float[] {128, 1_024, 2_048, 20_000, 60_000}) {
            assertEquals(far, FarPlane.believed(far));
            assertTrue(view(far).testAab(-far / 50, -4, -far * .9f, far / 50, 4, -far * .8f), "a ship at " + far);
        }
        assertEquals(Float.NaN, FarPlane.believed(Float.NaN), "nothing is made up of nothing");
    }

    @Test
    @DisplayName("distant terrain at its furthest still has the longer view, and reads the far plane it may move out")
    void distantTerrainStaysInView() {
        // What TerrainLodPass.extendProjection asks for: its radius, and the height of the eye over the lowest ground.
        float terrain = (float) Math.hypot(TerrainLodSettings.MAX_CHUNKS * 16 + 512, 2_000 + 128);
        assertEquals(terrain, FarPlane.believed(terrain), "no view of the ground is cut short");
        Matrix4f before = new Matrix4f().perspective((float) Math.toRadians(70), 16 / 9f, .05f, ACROSS_A_JUMP);
        assertFalse(before.perspectiveFar() > terrain, "a far plane it cannot read, and would pull in");
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(70), 16 / 9f, .05f,
                FarPlane.believed(ACROSS_A_JUMP));
        assertTrue(projection.perspectiveFar() > terrain, "far enough already: " + projection.perspectiveFar());
    }

    /** The test the game makes of what is in view, from the projection it makes ({@code GameRenderer}). */
    private static FrustumIntersection view(float far) {
        return new FrustumIntersection(new Matrix4f().perspective((float) Math.toRadians(70), 16 / 9f, .05f,
                FarPlane.believed(far)));
    }
}
