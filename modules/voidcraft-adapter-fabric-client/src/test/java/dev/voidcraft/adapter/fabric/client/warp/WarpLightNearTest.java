package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The near plane the Warp camera begins its view at. Only the camera-off path can run without a game: with the camera
 * on, {@code WarpCamera.watched()} reads {@code Minecraft.getInstance()}.
 */
class WarpLightNearTest {

    @Test
    void withTheCameraOffTheViewBeginsWhereItWould() {
        assertEquals(0.05f, WarpLight.near(0.05f));
        assertEquals(0.3f, WarpLight.near(0.3f));
    }

    /** What the camera-on branch computes for a hull of length L, replayed: max(own, min(4, 0.008 L)). */
    @Test
    void theRuleForAShipsLength() {
        assertEquals(0.24f, rule(0.05f, 30), 1e-6f);
        assertEquals(4f, rule(0.05f, 523), 1e-6f, "the Cosco: capped at four metres");
        assertEquals(0.05f, rule(0.05f, 2), 1e-6f, "never nearer than the game's own");
    }

    private static float rule(float own, double length) {
        return (float) Math.max(own, Math.min(4, length * 0.008));
    }
}
