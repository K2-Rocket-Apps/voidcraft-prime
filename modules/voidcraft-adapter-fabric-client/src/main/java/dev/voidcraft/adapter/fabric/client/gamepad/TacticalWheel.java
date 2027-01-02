package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.cap;
import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.held;
import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.pressed;
import static dev.voidcraft.client.gamepad.Pad.Action.BACK;
import static dev.voidcraft.client.gamepad.Pad.Action.TACTICAL_FIRE;
import static dev.voidcraft.client.gamepad.Pad.Action.TACTICAL_WHEEL;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_1;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_4;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_6;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_C;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_G;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_O;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_R;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_T;

import dev.voidcraft.client.gamepad.Pad.Sample;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The Tactical console's wheel: held, pointed at, and let go to choose. */
final class TacticalWheel {
    private static final String[] NAMES = {"next", "target", "fleet", "orders", "release", "shields", "camera",
        "torpedo"};
    private static final PadIcon[] ICONS = {PadIcon.NEXT_TARGET, PadIcon.TARGET, PadIcon.FLEET, PadIcon.ORDERS,
        PadIcon.RELEASE, PadIcon.SHIELD_POWER, PadIcon.CAMERA, PadIcon.TORPEDO};
    private static final int[] SHORTCUTS = {GLFW_KEY_T, GLFW_KEY_1, GLFW_KEY_6, GLFW_KEY_O, GLFW_KEY_R,
        GLFW_KEY_4, GLFW_KEY_C, GLFW_KEY_G};
    private final PadWheel face = new PadWheel();
    private boolean open;
    private int selected = -1;

    boolean open() {
        return open;
    }

    void reset() {
        open = false;
        selected = -1;
        face.reset();
    }

    void point(Sample now) {
        selected = face.point(now.lx(), now.ly(), now.rx(), now.ry(), selected);
    }

    boolean tick(Screen screen) {
        if (open && pressed(BACK)) {
            reset();
            return true;
        }
        if (held(TACTICAL_WHEEL) && (open || pressed(TACTICAL_WHEEL))) {
            open = true;
            return true;
        }
        if (open) {
            int chosen = selected;
            reset();
            if (chosen >= 0) {
                Navigation.key(screen, SHORTCUTS[chosen]);
            }
            return true;
        }
        if (pressed(TACTICAL_FIRE)) {
            Navigation.key(screen, GLFW_KEY_SPACE);
            return true;
        }
        return false;
    }

    void draw(GuiGraphics g, Font font) {
        List<PadWheel.Key> keys = new ArrayList<>();
        for (int i = 0; i < NAMES.length; i++) {
            keys.add(new PadWheel.Key(ICONS[i], Component.translatable("voidcraft.pad.tactical." + NAMES[i])));
        }
        face.draw(g, font, keys, selected, Component.translatable("voidcraft.pad.wheel.tactical"), 0, 1,
                Component.translatable("voidcraft.pad.wheel.release", cap(TACTICAL_WHEEL), cap(BACK)), 0);
    }
}
