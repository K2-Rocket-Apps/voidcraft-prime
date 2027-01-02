package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.CaptainHoloLayout.Key;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

/**
 * The second Captain's console's keyboard: while a name is typed into the crew page's field the field owns every key
 * but Escape and Tab, and otherwise Q, E, O and F press the foot row, leaving the first console's own keys to it.
 */
class CaptainHoloKeysTest {

    /** Every key that means something else on either console, and letters and digits a name is made of. */
    private static final int[] SHORTCUTS = {
        GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_E, GLFW.GLFW_KEY_O, GLFW.GLFW_KEY_F, GLFW.GLFW_KEY_I, GLFW.GLFW_KEY_H,
        GLFW.GLFW_KEY_RIGHT_BRACKET, GLFW.GLFW_KEY_LEFT_BRACKET, GLFW.GLFW_KEY_M, GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_V,
        GLFW.GLFW_KEY_0, GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_9, GLFW.GLFW_KEY_KP_0, GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT,
        GLFW.GLFW_KEY_A, GLFW.GLFW_KEY_Z, GLFW.GLFW_KEY_BACKSPACE, GLFW.GLFW_KEY_ENTER,
    };

    @Test
    @DisplayName("while a name is typed the field takes every key but Escape and Tab")
    void theFieldOwnsTheKeys() {
        for (int key : SHORTCUTS) {
            assertTrue(CaptainHoloScreen.fieldTakes(true, key), Integer.toString(key));
        }
        assertFalse(CaptainHoloScreen.fieldTakes(true, GLFW.GLFW_KEY_ESCAPE), "Escape still closes the console");
        assertFalse(CaptainHoloScreen.fieldTakes(true, GLFW.GLFW_KEY_TAB), "Tab still moves the focus");
    }

    @Test
    @DisplayName("with no name being typed the field takes nothing")
    void noFieldNoTaking() {
        for (int key : SHORTCUTS) {
            assertFalse(CaptainHoloScreen.fieldTakes(false, key), Integer.toString(key));
        }
        assertFalse(CaptainHoloScreen.fieldTakes(false, GLFW.GLFW_KEY_ESCAPE));
    }

    @Test
    @DisplayName("Q, E, O and F press the foot row; the cutaway keys and H are the first console's")
    void footKeys() {
        assertEquals(Optional.of(Key.PREVIOUS), CaptainHoloScreen.footKeyOf(GLFW.GLFW_KEY_Q));
        assertEquals(Optional.of(Key.NEXT), CaptainHoloScreen.footKeyOf(GLFW.GLFW_KEY_E));
        assertEquals(Optional.of(Key.OVERVIEW), CaptainHoloScreen.footKeyOf(GLFW.GLFW_KEY_O));
        assertEquals(Optional.of(Key.FULL_VIEW), CaptainHoloScreen.footKeyOf(GLFW.GLFW_KEY_F));
        for (int key : new int[] {GLFW.GLFW_KEY_I, GLFW.GLFW_KEY_RIGHT_BRACKET, GLFW.GLFW_KEY_LEFT_BRACKET,
            GLFW.GLFW_KEY_H, GLFW.GLFW_KEY_0, GLFW.GLFW_KEY_M}) {
            assertEquals(Optional.empty(), CaptainHoloScreen.footKeyOf(key), Integer.toString(key));
        }
    }
}
