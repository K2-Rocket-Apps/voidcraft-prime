package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.*;
import static dev.voidcraft.client.gamepad.Pad.Action.*;
import static org.lwjgl.glfw.GLFW.*;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

final class Keyboard {
    private static final String KEYS = "1234567890qwertyuiopasdfghjkl-zxcvbnm,./_:@!?#&+= ";
    boolean open;
    private boolean shift;
    private int index;

    void tick(Screen screen, int dx, int dy) {
        index = Math.floorMod(index + dx + dy * 10, KEYS.length());
        if (pressed(BACK)) {
            open = false;
        } else if (pressed(ORDERS)) {
            open = false;
            Navigation.key(screen, GLFW_KEY_ENTER);
        } else if (pressed(SECONDARY)) {
            Navigation.key(screen, GLFW_KEY_BACKSPACE);
        } else if (pressed(TABLET)) {
            shift = !shift;
        } else if (pressed(ACCEPT)) {
            screen.charTyped(letter(index), 0);
        }
    }

    private char letter(int at) {
        char key = KEYS.charAt(at);
        return shift ? Character.toUpperCase(key) : key;
    }

    void draw(Screen screen, GuiGraphics g, Font font) {
        int left = screen.width / 2 - 105;
        int top = Math.max(4, screen.height - 139);
        g.fill(left - 5, top - 5, left + 215, top + 115, 0xf7051827);
        for (int i = 0; i < KEYS.length(); i++) {
            int x = left + i % 10 * 21;
            int y = top + i / 10 * 19;
            g.fill(x, y, x + 20, y + 18, i == index ? 0xff098ea7 : 0xff15354b);
            g.drawCenteredString(font, letter(i) == ' ' ? "␣" : String.valueOf(letter(i)), x + 10, y + 5, -1);
        }
        String labels = hint(TABLET, "") + " Shift  " + hint(SECONDARY, "") + " Erase  " + hint(BACK, "")
                + " Done  " + hint(ORDERS, "") + " Enter";
        g.drawCenteredString(font, labels, screen.width / 2, top + 100, 0xffacf4ff);
    }
}
