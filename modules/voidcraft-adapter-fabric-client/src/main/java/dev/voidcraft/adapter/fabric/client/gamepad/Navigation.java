package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.*;
import static dev.voidcraft.client.gamepad.Pad.Action.*;
import static org.lwjgl.glfw.GLFW.*;

import dev.voidcraft.adapter.fabric.client.bridge.CaptainConsoleScreen;
import dev.voidcraft.adapter.fabric.client.bridge.HelmConsoleScreen;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDropdown;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen;
import dev.voidcraft.adapter.fabric.client.mixin.ContainerFocusAccessor;
import dev.voidcraft.adapter.fabric.client.mixin.ListFocusAccessor;
import dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.gamepad.Pad.Sample;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/** All activation goes back through the current screen, including modal overlays and hold-to-confirm keys. */
final class Navigation {
    private Screen owner;
    private Focus focus;
    private Focus heldAt;
    private int direction;
    private int repeat;
    private int button;
    private boolean pointer;
    private boolean orbiting;
    private int x;
    private int y;
    private final TacticalWheel wheel = new TacticalWheel();
    private final Keyboard keyboard = new Keyboard();

    Focus target(Screen screen) {
        return screen == owner ? focus : null;
    }

    void reset() {
        if (owner != null && heldAt != null && owner == Minecraft.getInstance().screen) {
            owner.mouseReleased(heldAt.cx(), heldAt.cy(), button);
        }
        owner = null;
        heldAt = null;
        focus = null;
        pointer = false;
        orbiting = false;
        keyboard.open = false;
        wheel.reset();
        direction = 0;
    }

    private static List<Focus> controls(Screen screen) {
        List<Focus> items = new ArrayList<>();
        for (var child : screen.children()) {
            if (child instanceof AbstractSelectionList<?> list && child instanceof ListFocusAccessor rows) {
                int height = Math.max(1, rows.voidcraft$height());
                int first = Math.max(0, (rows.voidcraft$top() - rows.voidcraft$row(0)) / height);
                for (int i = first; i < list.children().size(); ++i) {
                    int y = rows.voidcraft$row(i);
                    if (y + height / 2 >= rows.voidcraft$bottom()) {
                        break;
                    }
                    if (y + height / 2 >= rows.voidcraft$top()) {
                        items.add(new Focus(list.getRowLeft(), y, list.getRowWidth(), height - 4));
                    }
                }
            }
            if (child instanceof AbstractWidget w && w.visible && w.active) {
                items.add(new Focus(w.getX(), w.getY(), w.getWidth(), w.getHeight()));
            }
        }
        if (screen instanceof AbstractContainerScreen<?> menu && screen instanceof ContainerFocusAccessor origin) {
            for (var slot : menu.getMenu().slots) {
                if (slot.isActive()) {
                    items.add(new Focus(origin.voidcraft$left() + slot.x, origin.voidcraft$top() + slot.y, 16, 16));
                }
            }
        }
        if (screen instanceof FocusSurface custom) {
            custom.controls(items);
        }
        items.removeIf(f -> f.cx() < 0 || f.cy() < 0 || f.cx() >= screen.width || f.cy() >= screen.height
                || f.width() <= 0 || f.height() <= 0);
        return items;
    }

    static void key(Screen screen, int code) {
        screen.keyPressed(code, 0, 0);
        screen.keyReleased(code, 0, 0);
    }

    private boolean step(int dx, int dy) {
        int next = dx + 3 * dy;
        if (next == 0 || direction != next) {
            direction = next;
            repeat = 8;
            return next != 0;
        }
        if (--repeat <= 0) {
            repeat = 3;
            return true;
        }
        return false;
    }

    private static void sound(Minecraft client, float pitch) {
        client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, .35f));
    }

    void tick(Minecraft client, Screen screen, Sample input) {
        if (screen != owner) {
            reset();
            owner = screen;
            x = screen.width / 2;
            y = screen.height / 2;
        }
        if (screen instanceof Settings settings && settings.capture(input)) {
            return;
        }
        int dx = held(LEFT) ? -1 : held(RIGHT) ? 1 : Math.abs(input.lx()) > .5 ? (int) Math.signum(input.lx()) : 0;
        int dy = held(UP) ? -1 : held(DOWN) ? 1 : Math.abs(input.ly()) > .5 ? (int) Math.signum(input.ly()) : 0;
        if (dx != 0 && dy != 0) {
            if (Math.abs(input.ly()) > Math.abs(input.lx())) {
                dx = 0;
            } else {
                dy = 0;
            }
        }
        boolean move = step(dx, dy);
        if (keyboard.open) {
            keyboard.tick(screen, move ? dx : 0, move ? dy : 0);
            return;
        }
        if (heldAt != null && !(button == 0 ? held(ACCEPT) : held(SECONDARY))) {
            screen.mouseReleased(heldAt.cx(), heldAt.cy(), button);
            heldAt = null;
        }
        if (screen instanceof TacticalHoloScreen && wheel.tick(screen, input)) {
            return;
        }
        if (pressed(BACK)) {
            if (pointer) {
                pointer = false;
            } else {
                key(screen, GLFW_KEY_ESCAPE);
            }
            return;
        }
        // Replacing a live container screen tears down its menu and server subscription.
        if (pressed(SETTINGS) && !(screen instanceof Settings) && !(screen instanceof AbstractContainerScreen<?>)) {
            client.setScreen(new Settings(screen));
            return;
        }
        if (pressed(TYPE)) {
            keyboard.open = true;
            return;
        }
        if (screen instanceof HelmConsoleScreen helm && helm.padFlight(input)) {
            return;
        }
        if (pressed(ORDERS) || pressed(TABLET)) {
            if (screen instanceof TacticalHoloScreen) {
                key(screen, pressed(ORDERS) ? GLFW_KEY_O : GLFW_KEY_J);
            } else if (screen instanceof WarpPanelScreen warp && pressed(ORDERS)) {
                warp.watch();
            } else if (screen instanceof CaptainConsoleScreen) {
                key(screen, pressed(ORDERS) ? GLFW_KEY_W : GLFW_KEY_M);
            } else {
                key(screen, pressed(ORDERS) ? GLFW_KEY_ENTER : GLFW_KEY_TAB);
            }
            return;
        }
        if (pressed(AIM)) {
            pointer = !pointer;
            Focus target = screen instanceof FocusSurface custom ? custom.hologram() : focus;
            if (target != null) {
                x = target.cx();
                y = target.cy();
            }
        }
        List<Focus> items = controls(screen);
        int index = items.indexOf(focus);
        if (index < 0 && !items.isEmpty()) {
            index = 0;
        }
        if (screen.getFocused() instanceof HoloDropdown dropdown && dropdown.isOpen() && move) {
            dropdown.keyPressed(dy < 0 || dx < 0 ? GLFW_KEY_UP : GLFW_KEY_DOWN, 0, 0);
            return;
        }
        if (pointer) {
            x = Math.max(0, Math.min(screen.width - 1, x + (int) Math.round(input.lx() * 10)));
            y = Math.max(0, Math.min(screen.height - 1, y + (int) Math.round(input.ly() * 10)));
            focus = new Focus(x - 3, y - 3, 7, 7);
            if (heldAt != null) {
                screen.mouseDragged(x, y, button, x - heldAt.cx(), y - heldAt.cy());
                heldAt = focus;
            }
        } else {
            if (move || pressed(PREVIOUS) || pressed(NEXT)) {
                if (items.isEmpty()) {
                    key(screen, dx < 0 ? GLFW_KEY_LEFT : dx > 0 ? GLFW_KEY_RIGHT
                            : dy < 0 ? GLFW_KEY_UP : GLFW_KEY_DOWN);
                } else if (pressed(PREVIOUS) || pressed(NEXT)) {
                    index = Math.floorMod(index + (pressed(NEXT) ? 1 : -1), items.size());
                } else {
                    index = Focus.next(items, index, dx, dy);
                }
                sound(client, 1.45f);
            }
            focus = index < 0 ? null : items.get(index);
        }
        Focus area = screen instanceof FocusSurface custom ? custom.hologram() : null;
        Focus at = area != null ? area : focus != null ? focus : new Focus(x, y, 1, 1);
        if (held(ZOOM_IN) || held(ZOOM_OUT)) {
            screen.mouseScrolled(at.cx(), at.cy(), held(ZOOM_IN) ? 1 : -1);
        }
        if (area != null && (input.rx() != 0 || input.ry() != 0)) {
            if (!orbiting && screen instanceof TacticalHoloScreen tactical) {
                tactical.startOrbit();
            }
            orbiting = true;
            screen.mouseDragged(at.cx(), at.cy(), 0, input.rx() * 9, input.ry() * 9);
        } else if (orbiting) {
            if (screen instanceof TacticalHoloScreen tactical) {
                tactical.endOrbit();
            }
            orbiting = false;
        } else if (Math.abs(input.ry()) > .45) {
            screen.mouseScrolled(at.cx(), at.cy(), -Math.signum(input.ry()));
        } else if (focus != null && Math.abs(input.rx()) > .45) {
            for (var child : screen.children()) {
                if (child instanceof AbstractSliderButton slider && slider.isMouseOver(focus.cx(), focus.cy())) {
                    int key = input.rx() < 0 ? GLFW_KEY_LEFT : GLFW_KEY_RIGHT;
                    if (!slider.keyPressed(key, 0, 0)) {
                        slider.keyPressed(GLFW_KEY_ENTER, 0, 0);
                        slider.keyPressed(key, 0, 0);
                    }
                }
            }
        }
        // In Tactical focus mode the alternate button modifies a gun selection to open individual mounts.
        boolean alternate = pressed(SECONDARY) && (pointer || !(screen instanceof TacticalHoloScreen));
        if ((pressed(ACCEPT) || alternate) && heldAt == null) {
            sound(client, .95f);
            if (focus == null) {
                key(screen, GLFW_KEY_ENTER);
                return;
            }
            button = pressed(ACCEPT) ? 0 : 1;
            heldAt = focus;
            screen.mouseClicked(focus.cx(), focus.cy(), button);
            if (client.screen != screen) {
                heldAt = null;
                return;
            }
            if (screen.getFocused() instanceof EditBox && button == 0 && client.screen == screen) {
                keyboard.open = true;
            }
        }
    }

    void draw(Screen screen, GuiGraphics g, Font font) {
        if (owner != screen || wheel.draw(screen, g, font)) {
            return;
        }
        if (keyboard.open) {
            keyboard.draw(screen, g, font);
            return;
        }
        if (focus != null) {
            int x0 = focus.x() - 2;
            int y0 = focus.y() - 2;
            int w = focus.width() + 4;
            int h = focus.height() + 4;
            g.renderOutline(x0 - 1, y0 - 1, w + 2, h + 2, 0xe0001524);
            g.renderOutline(x0, y0, w, h, heldAt == null ? 0xff61f6ff : 0xffffc64d);
            g.fill(x0, y0, x0 + Math.min(7, w), y0 + 2, 0xffffffff);
        }
        if (!(screen instanceof CaptainConsoleScreen)) {
            String hint = hint(ACCEPT, "") + " Select   " + hint(BACK, "") + " Back   "
                    + hint(AIM, "") + (pointer ? " Focus" : " Aim");
            if (screen instanceof HelmConsoleScreen helm && helm.flightActive()) {
                hint = hint(ACCEPT, "") + " Stop   " + hint(TABLET, "") + " Panel   Sticks / triggers  Presets";
            } else if (screen instanceof WarpPanelScreen) {
                hint += "   " + hint(ORDERS, "") + " Camera";
            } else if (screen instanceof Settings) {
                hint += "   Right stick  Adjust";
            } else if (!(screen instanceof AbstractContainerScreen<?>)) {
                hint += "   " + hint(SETTINGS, "") + " Controls";
            }
            if (screen instanceof TacticalHoloScreen) {
                hint = hint(ACCEPT, "") + " Select   " + hint(BACK, "") + " Back   " + hint(TABLET, "")
                        + " Tablet   " + hint(ORDERS, "") + " Orders   " + hint(TACTICAL_WHEEL, "")
                        + " Wheel   " + hint(TACTICAL_FIRE, "") + " Fire";
            }
            g.drawCenteredString(font, hint, screen.width / 2, screen.height - 10, 0xffb9f6ff);
        }
    }
}
