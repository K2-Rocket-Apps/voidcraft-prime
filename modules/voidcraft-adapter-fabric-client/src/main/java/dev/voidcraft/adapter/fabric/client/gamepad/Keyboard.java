package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.cap;
import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.held;
import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.pressed;
import static dev.voidcraft.client.gamepad.Pad.Action.ACCEPT;
import static dev.voidcraft.client.gamepad.Pad.Action.BACK;
import static dev.voidcraft.client.gamepad.Pad.Action.NEXT;
import static dev.voidcraft.client.gamepad.Pad.Action.ORDERS;
import static dev.voidcraft.client.gamepad.Pad.Action.PREVIOUS;
import static dev.voidcraft.client.gamepad.Pad.Action.SECONDARY;
import static dev.voidcraft.client.gamepad.Pad.Action.TABLET;
import static dev.voidcraft.client.gamepad.Pad.Action.TYPE;
import static dev.voidcraft.client.gamepad.Pad.Action.ZOOM_IN;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_TAB;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Types into whatever field the screen has, in the usual key order, with a button of its own for what is used most. */
final class Keyboard {

    static final int ACROSS = 10;
    private static final String[] PAGES = {"1234567890qwertyuiopasdfghjkl'zxcvbnm,.?",
            "1234567890@#$%&*()-_=+[]{}<>|\\;:\"/!~`^,.?"};
    private static final int KEY_W = 21;
    private static final int KEY_H = 19;
    private static final int REPEAT_AFTER = 7;

    private boolean open;
    private boolean shift;
    private int page;
    private int index = ACROSS;
    private int erasing;
    private double lightX;
    private double lightY;
    private long last;

    boolean open() {
        return open;
    }

    void show() {
        open = true;
        erasing = 0;
    }

    void close() {
        open = false;
        shift = false;
        page = 0;
    }

    /** @return the key that many places on, staying in its row or its column and coming round at their ends */
    static int moved(int from, int dx, int dy, int count) {
        int row = from / ACROSS;
        int column = Math.floorMod(from % ACROSS + dx, ACROSS);
        int rows = count / ACROSS;
        return Math.floorMod(row + dy, rows) * ACROSS + column;
    }

    void tick(Minecraft client, Screen screen, int dx, int dy) {
        if (dx != 0 || dy != 0) {
            index = moved(index, dx, dy, PAGES[page].length());
            Navigation.sound(client, 1.6f);
        }
        erasing = held(SECONDARY) ? erasing + 1 : 0;
        if (pressed(BACK)) {
            close();
        } else if (pressed(ORDERS)) {
            close();
            Navigation.key(screen, GLFW_KEY_ENTER);
        } else if (pressed(SECONDARY) || erasing > REPEAT_AFTER) {
            Navigation.key(screen, GLFW_KEY_BACKSPACE);
        } else if (pressed(TYPE)) {
            shift = !shift;
        } else if (pressed(ZOOM_IN)) {
            page = 1 - page;
        } else if (pressed(TABLET)) {
            screen.charTyped(' ', 0);
        } else if (pressed(PREVIOUS) || pressed(NEXT)) {
            Navigation.key(screen, pressed(NEXT) ? GLFW_KEY_RIGHT : GLFW_KEY_LEFT);
        } else if (pressed(ACCEPT)) {
            screen.charTyped(letter(index), 0);
            Navigation.sound(client, 1.2f);
            shift = false;
        } else if (pressed(dev.voidcraft.client.gamepad.Pad.Action.SETTINGS)) {
            // The game completes commands and names with this key.
            Navigation.key(screen, GLFW_KEY_TAB);
        }
    }

    private char letter(int at) {
        char key = PAGES[page].charAt(at);
        return shift ? Character.toUpperCase(key) : key;
    }

    void draw(Screen screen, GuiGraphics g, Font font) {
        int rows = PAGES[page].length() / ACROSS;
        int w = ACROSS * KEY_W;
        int h = rows * KEY_H;
        int left = screen.width / 2 - w / 2;
        int top = Math.max(28, screen.height - h - 30);
        EditBox field = screen.getFocused() instanceof EditBox box ? box : null;
        if (field != null && field.getY() > top - 24 && field.getY() < top + h + 8) {
            // A field the keys would cover is read above them. Chat and the sign keep their own line in sight.
            top = Math.max(28, field.getY() - h - 14);
        }
        PadArt.panel(g, left - 8, top - 8, w + 16, h + 16, .95, .5);
        long now = System.nanoTime();
        double part = last == 0 || now - last > 250_000_000L ? 1 : 1 - Math.exp(-(now - last) / 1e9 * 28);
        last = now;
        lightX += (left + index % ACROSS * KEY_W - lightX) * part;
        lightY += (top + index / ACROSS * KEY_H - lightY) * part;
        for (int i = 0; i < PAGES[page].length(); i++) {
            int x = left + i % ACROSS * KEY_W;
            int y = top + i / ACROSS * KEY_H;
            g.fill(x + 1, y + 1, x + KEY_W - 1, y + KEY_H - 1, i == index ? 0xD00F7E99 : 0x8012384C);
            g.drawCenteredString(font, String.valueOf(letter(i)), x + KEY_W / 2, y + 6, i == index ? 0xFFFFFFFF
                    : PadArt.SOFT);
        }
        PadArt.frame(g, lightX + 1, lightY + 1, KEY_W - 2, KEY_H - 2, held(ACCEPT) ? 1 : 0);
        PadArt.hints(g, font, Component.translatable(shift ? "voidcraft.pad.hints.keys.shift"
                : "voidcraft.pad.hints.keys", cap(ACCEPT), cap(SECONDARY), cap(TABLET), cap(TYPE), cap(ZOOM_IN),
                cap(ORDERS), cap(BACK)), screen.width, screen.height);
    }
}
