package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.*;
import static dev.voidcraft.client.gamepad.Pad.Action.*;
import static org.lwjgl.glfw.GLFW.*;

import dev.voidcraft.client.gamepad.Pad.Sample;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

final class TacticalWheel {
    private static final String[] LABELS = {"Next ship", "Target", "Fleet", "Orders", "Release", "Shields",
        "Camera", "Torpedo"};
    private static final int[] SHORTCUTS = {GLFW_KEY_T, GLFW_KEY_1, GLFW_KEY_6, GLFW_KEY_O, GLFW_KEY_R,
        GLFW_KEY_4, GLFW_KEY_C, GLFW_KEY_G};
    private boolean open;
    private int selected = -1;

    void reset() {
        open = false;
        selected = -1;
    }

    boolean tick(Screen screen, Sample sample) {
        if (open && pressed(BACK)) {
            reset();
            return true;
        }
        if (held(TACTICAL_WHEEL) && (open || pressed(TACTICAL_WHEEL))) {
            open = true;
            if (Math.hypot(sample.lx(), sample.ly()) > .45) {
                selected = Math.floorMod((int) Math.round(Math.atan2(sample.lx(), -sample.ly()) * 4 / Math.PI), 8);
            }
            return true;
        }
        if (open) {
            if (selected >= 0) {
                Navigation.key(screen, SHORTCUTS[selected]);
            }
            reset();
            return true;
        }
        if (pressed(TACTICAL_FIRE)) {
            Navigation.key(screen, GLFW_KEY_SPACE);
            return true;
        }
        return false;
    }

    boolean draw(Screen screen, GuiGraphics g, Font font) {
        if (!open) {
            return false;
        }
        int x = screen.width / 2;
        int y = screen.height / 2;
        g.fill(x - 106, y - 77, x + 106, y + 77, 0xed031424);
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4;
            g.drawCenteredString(font, LABELS[i], x + (int) (77 * Math.sin(angle)),
                    y - 4 - (int) (62 * Math.cos(angle)), selected == i ? 0xffffc853 : 0xffaffaff);
        }
        g.drawCenteredString(font, hint(BACK, "") + " Cancel", x, y - 4, 0xfffff6dd);
        return true;
    }
}
