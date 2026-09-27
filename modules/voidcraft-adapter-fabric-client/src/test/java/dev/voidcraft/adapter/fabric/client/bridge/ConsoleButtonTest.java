package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

/**
 * A console command key keeps focus after a click like any button, but Space or Enter must not press it
 * again: that re-sent the last Emergency Stop, Release or overcharge a crew member had clicked.
 */
class ConsoleButtonTest {

    @Test
    @DisplayName("Space and Enter never press a console key, and the key does not consume them")
    void keyboardDoesNotPress() {
        AtomicInteger presses = new AtomicInteger();
        Button key = ConsoleButton.command(Component.literal("E-STOP"), pressed -> presses.incrementAndGet())
                .bounds(10, 20, 60, 16)
                .build();
        key.setFocused(true);
        assertFalse(key.keyPressed(GLFW.GLFW_KEY_SPACE, 0, 0), "Space falls through to the screen");
        assertFalse(key.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0), "Enter falls through to the screen");
        assertFalse(key.keyPressed(GLFW.GLFW_KEY_KP_ENTER, 0, 0));
        assertFalse(key.keyPressed(GLFW.GLFW_KEY_E, 0, 0), "E still reaches the screen and closes it");
        assertEquals(0, presses.get(), "no command was sent from the keyboard");
    }

    @Test
    @DisplayName("a press still sends the command, at the bounds it was given")
    void pressStillSends() {
        AtomicInteger presses = new AtomicInteger();
        Button key = ConsoleButton.command(Component.literal("FWD"), pressed -> presses.incrementAndGet())
                .bounds(10, 20, 60, 16)
                .build();
        key.onPress();
        assertEquals(1, presses.get());
        assertEquals(10, key.getX());
        assertEquals(20, key.getY());
        assertEquals(60, key.getWidth());
        assertEquals(16, key.getHeight());
    }
}
