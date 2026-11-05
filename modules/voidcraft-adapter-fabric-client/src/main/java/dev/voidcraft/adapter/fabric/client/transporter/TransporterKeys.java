package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

/**
 * The transporter console's focused-view keys (ADR-0152 Amendment 6, plan section 6.8), each a rebindable
 * {@link KeyMapping} under "Voidcraft Transporter". They are read only while the console's screen is open, so they
 * never take a key from gameplay.
 */
public final class TransporterKeys {

    /** The Controls category. */
    public static final String CATEGORY = "key.categories.voidcraft.transporter";

    private static KeyMapping physical;
    private static KeyMapping technical;
    private static KeyMapping cutaway;
    private static KeyMapping reset;
    private static KeyMapping deckDown;
    private static KeyMapping deckUp;
    private static KeyMapping lock;
    private static KeyMapping energize;
    private static KeyMapping abort;

    private TransporterKeys() {
    }

    /** Registers the mappings; once, at client start. */
    public static void registerAll() {
        physical = key("key.voidcraft.transporter.physical", GLFW.GLFW_KEY_1);
        technical = key("key.voidcraft.transporter.technical", GLFW.GLFW_KEY_2);
        cutaway = key("key.voidcraft.transporter.cutaway", GLFW.GLFW_KEY_3);
        reset = key("key.voidcraft.transporter.reset", GLFW.GLFW_KEY_R);
        deckDown = key("key.voidcraft.transporter.deck_down", GLFW.GLFW_KEY_LEFT_BRACKET);
        deckUp = key("key.voidcraft.transporter.deck_up", GLFW.GLFW_KEY_RIGHT_BRACKET);
        lock = key("key.voidcraft.transporter.lock", GLFW.GLFW_KEY_L);
        energize = key("key.voidcraft.transporter.energize", GLFW.GLFW_KEY_E);
        abort = key("key.voidcraft.transporter.abort", GLFW.GLFW_KEY_X);
    }

    /** What a key press on the focused view means. */
    public enum Action {
        /** Physical mode. */
        PHYSICAL,
        /** Technical mode. */
        TECHNICAL,
        /** Cutaway mode. */
        CUTAWAY,
        /** Reset the view. */
        RESET,
        /** The deck below. */
        DECK_DOWN,
        /** The deck above. */
        DECK_UP,
        /** LOCK. */
        LOCK,
        /** ENERGIZE. */
        ENERGIZE,
        /** ABORT. */
        ABORT
    }

    /**
     * @param keyCode the key
     * @param scanCode its scan code
     * @return what it does on the focused view, or null for nothing
     */
    public static Action actionOf(int keyCode, int scanCode) {
        if (physical == null) {
            return null;
        }
        if (keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
            return Action.DECK_DOWN;
        }
        if (keyCode == GLFW.GLFW_KEY_PAGE_UP) {
            return Action.DECK_UP;
        }
        KeyMapping[] keys = {physical, technical, cutaway, reset, deckDown, deckUp, lock, energize, abort};
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].matches(keyCode, scanCode)) {
                return Action.values()[i];
            }
        }
        return null;
    }

    private static KeyMapping key(String name, int glfwKey) {
        return KeyBindingHelper.registerKeyBinding(new KeyMapping(name, InputConstants.Type.KEYSYM, glfwKey, CATEGORY));
    }
}
