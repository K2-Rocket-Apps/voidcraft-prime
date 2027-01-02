package dev.voidcraft.adapter.fabric.client.fighter;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * The fighter's keys, each one rebindable in Controls. They are read from the keyboard itself, so they may share keys
 * with the ordinary game (W, A, S, D, SHIFT) without taking them from it.
 */
final class FighterKeys {

    /** Starts with the older fighter profile's prefix: a mapping named so never takes a key from the ordinary game. */
    private static final String PREFIX = FighterFlightInput.PREFIX + "ace.";
    private static final String CATEGORY = "key.categories.voidcraft.fighter_arena";

    enum Key {
        FASTER("faster", GLFW.GLFW_KEY_W), SLOWER("slower", GLFW.GLFW_KEY_S), LEFT("left", GLFW.GLFW_KEY_A),
        RIGHT("right", GLFW.GLFW_KEY_D), UP("up", GLFW.GLFW_KEY_SPACE), DOWN("down", GLFW.GLFW_KEY_C),
        ROLL_LEFT("roll_left", GLFW.GLFW_KEY_Q), ROLL_RIGHT("roll_right", GLFW.GLFW_KEY_E),
        BOOST("boost", GLFW.GLFW_KEY_LEFT_SHIFT), BRAKE("brake", GLFW.GLFW_KEY_LEFT_CONTROL),
        DRIFT("drift", GLFW.GLFW_KEY_F), FLIP("flip", GLFW.GLFW_KEY_R), ASSIST("assist", GLFW.GLFW_KEY_X),
        CAMERA("camera", GLFW.GLFW_KEY_V), LOOK("look", GLFW.GLFW_KEY_LEFT_ALT), ARCADE("arcade", GLFW.GLFW_KEY_1),
        SIM_LITE("sim_lite", GLFW.GLFW_KEY_2), DOGFIGHT("dogfight", GLFW.GLFW_KEY_3),
        ACTIVITY("activity", GLFW.GLFW_KEY_N), HELP("help", GLFW.GLFW_KEY_H),
        STAND("stand", GLFW.GLFW_KEY_BACKSLASH), FIRE("fire", GLFW.GLFW_MOUSE_BUTTON_LEFT);

        private final String name;
        private final int code;

        Key(String name, int code) {
            this.name = name;
            this.code = code;
        }
    }

    private static final Map<Key, KeyMapping> KEYS = new EnumMap<>(Key.class);
    private static final Map<Key, Boolean> WAS = new EnumMap<>(Key.class);

    private FighterKeys() {
    }

    static void register() {
        for (Key key : Key.values()) {
            KEYS.put(key, KeyBindingHelper.registerKeyBinding(new KeyMapping(PREFIX + key.name,
                    key == Key.FIRE ? InputConstants.Type.MOUSE : InputConstants.Type.KEYSYM, key.code, CATEGORY)));
        }
    }

    /** Drops presses of other bindings on the fighter's keys, so H does not also change the combat HUD behind it. */
    static void keepFromOthers(KeyMapping[] all) {
        Set<InputConstants.Key> mine = KEYS.values().stream().map(KeyBindingHelper::getBoundKeyOf)
                .collect(Collectors.toSet());
        for (KeyMapping other : all) {
            if (!KEYS.containsValue(other) && mine.contains(KeyBindingHelper.getBoundKeyOf(other))) {
                FighterPilot.drain(other);
            }
        }
    }

    /** @return whether a key is held now */
    static boolean down(Key key) {
        KeyMapping mapping = KEYS.get(key);
        Minecraft client = Minecraft.getInstance();
        if (mapping == null || client.screen != null || !client.isWindowActive()) {
            return false;
        }
        InputConstants.Key bound = KeyBindingHelper.getBoundKeyOf(mapping);
        long window = client.getWindow().getWindow();
        if (bound.getValue() < 0) {
            return false;
        }
        return bound.getType() == InputConstants.Type.MOUSE
                ? GLFW.glfwGetMouseButton(window, bound.getValue()) == GLFW.GLFW_PRESS
                : InputConstants.isKeyDown(window, bound.getValue());
    }

    /** @return whether a key went down since this was last asked, which is once a frame for every key */
    static boolean pressed(Key key) {
        boolean now = down(key);
        boolean was = WAS.getOrDefault(key, true);
        WAS.put(key, now);
        return now && !was;
    }

    /** @return what the key is called, for the help panel */
    static String name(Key key) {
        KeyMapping mapping = KEYS.get(key);
        return mapping == null ? "" : mapping.getTranslatedKeyMessage().getString().toUpperCase(java.util.Locale.ROOT);
    }
}
