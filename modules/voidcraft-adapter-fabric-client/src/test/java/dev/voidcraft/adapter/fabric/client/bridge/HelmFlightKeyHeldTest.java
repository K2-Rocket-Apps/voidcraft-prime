package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

/**
 * A Helm flight key reads held when the pilot holds its bound key even though Minecraft gave that key to another
 * mapping (the solo shuttle smoke's roll right, C, which vanilla's save-hotbar activator shares), and only then.
 */
class HelmFlightKeyHeldTest {

    private static final InputConstants.Key C = InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_C);
    private static final IntPredicate NOTHING_DOWN = key -> false;

    @Test
    void theMappingsOwnStateIsEnough() {
        assertTrue(HelmFlightView.held(true, C, NOTHING_DOWN));
    }

    @Test
    void theBoundKeyPhysicallyDownCountsWhenTheMappingReadsUp() {
        assertTrue(HelmFlightView.held(false, C, key -> key == GLFW.GLFW_KEY_C));
    }

    @Test
    void anotherKeyDownDoesNot() {
        assertFalse(HelmFlightView.held(false, C, key -> key == GLFW.GLFW_KEY_X));
        assertFalse(HelmFlightView.held(false, C, NOTHING_DOWN));
    }

    @Test
    void anUnboundOrMouseMappingIsReadFromTheMappingAlone() {
        IntPredicate everythingDown = key -> true;
        assertFalse(HelmFlightView.held(false, InputConstants.UNKNOWN, everythingDown));
        assertFalse(HelmFlightView.held(false, InputConstants.Type.MOUSE.getOrCreate(GLFW.GLFW_MOUSE_BUTTON_LEFT),
                everythingDown));
    }
}
