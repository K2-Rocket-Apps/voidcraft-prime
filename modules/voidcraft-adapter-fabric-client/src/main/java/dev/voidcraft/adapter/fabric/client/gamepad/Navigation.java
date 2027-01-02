package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.cap;
import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.held;
import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.pressed;
import static dev.voidcraft.client.gamepad.Pad.Action.ACCEPT;
import static dev.voidcraft.client.gamepad.Pad.Action.AIM;
import static dev.voidcraft.client.gamepad.Pad.Action.BACK;
import static dev.voidcraft.client.gamepad.Pad.Action.DOWN;
import static dev.voidcraft.client.gamepad.Pad.Action.LEFT;
import static dev.voidcraft.client.gamepad.Pad.Action.NEXT;
import static dev.voidcraft.client.gamepad.Pad.Action.ORDERS;
import static dev.voidcraft.client.gamepad.Pad.Action.PREVIOUS;
import static dev.voidcraft.client.gamepad.Pad.Action.RIGHT;
import static dev.voidcraft.client.gamepad.Pad.Action.SECONDARY;
import static dev.voidcraft.client.gamepad.Pad.Action.SETTINGS;
import static dev.voidcraft.client.gamepad.Pad.Action.TABLET;
import static dev.voidcraft.client.gamepad.Pad.Action.TACTICAL_FIRE;
import static dev.voidcraft.client.gamepad.Pad.Action.TACTICAL_WHEEL;
import static dev.voidcraft.client.gamepad.Pad.Action.TYPE;
import static dev.voidcraft.client.gamepad.Pad.Action.UP;
import static dev.voidcraft.client.gamepad.Pad.Action.ZOOM_IN;
import static dev.voidcraft.client.gamepad.Pad.Action.ZOOM_OUT;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_J;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_M;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_O;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_TAB;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_UP;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_W;

import dev.voidcraft.adapter.fabric.client.bridge.CaptainConsoleScreen;
import dev.voidcraft.adapter.fabric.client.bridge.HelmConsoleScreen;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDropdown;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen;
import dev.voidcraft.adapter.fabric.client.mixin.ContainerFocusAccessor;
import dev.voidcraft.adapter.fabric.client.mixin.CreativeTabAccessor;
import dev.voidcraft.adapter.fabric.client.mixin.ListFocusAccessor;
import dev.voidcraft.adapter.fabric.client.mixin.MousePointerAccessor;
import dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen;
import dev.voidcraft.client.gamepad.Cursor;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.gamepad.Steps;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.impl.client.itemgroup.CreativeGuiExtensions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import org.lwjgl.glfw.GLFW;

/**
 * The pad in any screen of the game. Its cursor is the game's own pointer, moved in every drawn frame: what a mouse
 * shows by pointing, such as a tooltip or a lit key, the pad shows too. All activation goes through the current screen,
 * including modal overlays and hold-to-confirm keys.
 */
final class Navigation {
    private static final double SCROLLS = 11;
    private static final double ZOOMS = 16;
    private static final double LIST_SPEED = 620;
    private static final double ORBIT_SPEED = 190;
    private static final double SLIDER_STEPS = 18;
    private static final int FIRST_REPEAT = 7;
    private static final int NEXT_REPEAT = 2;
    private static final int PAGES_AT_MOST = 12;

    private final Cursor cursor = new Cursor();
    private final Steps scroll = new Steps();
    private final Steps zoom = new Steps();
    private final Steps slide = new Steps();
    private final TacticalWheel wheel = new TacticalWheel();
    private final Keyboard keyboard = new Keyboard();
    private Screen owner;
    private Focus focus;
    private boolean dragging;
    private int button;
    private int direction;
    private int repeat;
    private boolean orbiting;
    private double snap;
    private double press;
    /** The box the frame is drawn round, easing from one control to the next. */
    private final double[] shown = new double[4];

    void reset() {
        if (owner != null && dragging && owner == Minecraft.getInstance().screen) {
            owner.mouseReleased(cursor.x(), cursor.y(), button);
        }
        if (orbiting && owner instanceof TacticalHoloScreen tactical) {
            tactical.endOrbit();
        }
        owner = null;
        dragging = false;
        focus = null;
        orbiting = false;
        keyboard.close();
        wheel.reset();
        direction = 0;
        snap = 0;
        press = 0;
    }

    /** Gives the pointer back to the mouse, where the cursor is. */
    void handOver(Minecraft client) {
        long window = client.getWindow().getWindow();
        if (client.screen != null && GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_HIDDEN) {
            GLFW.glfwSetCursorPos(window, client.mouseHandler.xpos(), client.mouseHandler.ypos());
            GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        }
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
            repeat = FIRST_REPEAT;
            return next != 0;
        }
        if (--repeat <= 0) {
            repeat = NEXT_REPEAT;
            return true;
        }
        return false;
    }

    static void sound(Minecraft client, float pitch) {
        client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, .35f));
    }

    private void begin(Screen screen) {
        reset();
        owner = screen;
        List<Focus> items = controls(screen);
        if (items.isEmpty()) {
            cursor.place(screen.width / 2.0, screen.height / 2.0);
        } else {
            cursor.place(items.get(0).cx(), items.get(0).cy());
            cursor.glide(items.get(0));
        }
        shown[0] = cursor.x();
        shown[1] = cursor.y();
        shown[2] = 0;
        shown[3] = 0;
    }

    /** Whether the sticks mean something else than the cursor just now. */
    private boolean elsewhere(Screen screen) {
        return keyboard.open() || wheel.open() || screen instanceof Settings settings && settings.listening()
                || screen instanceof HelmConsoleScreen helm && helm.flightActive();
    }

    /** One drawn frame: the cursor, scrolling, zooming and turning a hologram. */
    void frame(Minecraft client, Screen screen, Sample input, double seconds) {
        if (screen != owner) {
            begin(screen);
        }
        hidePointer(client);
        if (wheel.open()) {
            wheel.point(input);
        }
        if (elsewhere(screen)) {
            return;
        }
        List<Focus> items = controls(screen);
        double oldX = cursor.x();
        double oldY = cursor.y();
        cursor.move(input.lx(), input.ly(), seconds, Gamepad.profile().cursor / 100.0, dragging ? List.of() : items,
                screen.width, screen.height);
        focus = cursor.over(items);
        ease(seconds);
        pointer(client, screen);
        if (cursor.x() != oldX || cursor.y() != oldY) {
            screen.mouseMoved(cursor.x(), cursor.y());
            if (dragging) {
                screen.mouseDragged(cursor.x(), cursor.y(), button, cursor.x() - oldX, cursor.y() - oldY);
            }
        }
        Focus area = screen instanceof FocusSurface custom ? custom.hologram() : null;
        boolean onArea = area != null && area.width() > 0;
        double zx = onArea ? area.cx() : cursor.x();
        double zy = onArea ? area.cy() : cursor.y();
        int zooming = zoom.take((held(ZOOM_IN) ? 1 : 0) - (held(ZOOM_OUT) ? 1 : 0), seconds, ZOOMS);
        if (zooming != 0 && !(screen instanceof PadPages)) {
            screen.mouseScrolled(zx, zy, zooming);
        }
        if (onArea && (input.rx() != 0 || input.ry() != 0)) {
            if (!orbiting && screen instanceof TacticalHoloScreen tactical) {
                tactical.startOrbit();
            }
            orbiting = true;
            double turn = ORBIT_SPEED * Math.min(.1, seconds);
            screen.mouseDragged(zx, zy, 0, input.rx() * turn, input.ry() * turn);
        } else if (orbiting) {
            if (screen instanceof TacticalHoloScreen tactical) {
                tactical.endOrbit();
            }
            orbiting = false;
        } else if (!slide(screen, input, seconds)) {
            scroll(screen, input.ry(), seconds);
        }
    }

    private boolean slide(Screen screen, Sample input, double seconds) {
        for (var child : screen.children()) {
            if (child instanceof AbstractSliderButton slider && slider.isMouseOver(cursor.x(), cursor.y())
                    && Math.abs(input.ry()) < .5) {
                int steps = slide.take(input.rx(), seconds, SLIDER_STEPS);
                int key = steps < 0 ? GLFW_KEY_LEFT : GLFW_KEY_RIGHT;
                for (int i = 0; i < Math.abs(steps); i++) {
                    if (!slider.keyPressed(key, 0, 0)) {
                        slider.keyPressed(GLFW_KEY_ENTER, 0, 0);
                        slider.keyPressed(key, 0, 0);
                    }
                }
                return true;
            }
        }
        slide.take(0, seconds, SLIDER_STEPS);
        return false;
    }

    private void scroll(Screen screen, double push, double seconds) {
        for (var child : screen.children()) {
            if (child instanceof AbstractSelectionList<?> list && list.isMouseOver(cursor.x(), cursor.y())) {
                // The game's own lists can stand anywhere, so they glide instead of jumping from row to row.
                if (push != 0) {
                    list.setScrollAmount(list.getScrollAmount() + push * LIST_SPEED * Math.min(.1, seconds));
                }
                return;
            }
        }
        int steps = scroll.take(-push, seconds, SCROLLS);
        for (int i = 0; i < Math.abs(steps); i++) {
            screen.mouseScrolled(cursor.x(), cursor.y(), Math.signum(steps));
        }
    }

    private void ease(double seconds) {
        double part = 1 - Math.exp(-Math.min(.1, seconds) * 26);
        if (focus != null) {
            double[] to = {focus.x(), focus.y(), focus.width(), focus.height()};
            for (int i = 0; i < shown.length; i++) {
                shown[i] += (to[i] - shown[i]) * part;
            }
        } else {
            shown[0] = cursor.x();
            shown[1] = cursor.y();
            shown[2] = 0;
            shown[3] = 0;
        }
        snap += ((focus == null ? 0 : 1) - snap) * part;
        press += ((dragging ? 1 : 0) - press) * part;
    }

    private static void hidePointer(Minecraft client) {
        long window = client.getWindow().getWindow();
        if (GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_NORMAL) {
            GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_HIDDEN);
        }
    }

    /** The cursor becomes what the game believes the mouse to be. */
    private void pointer(Minecraft client, Screen screen) {
        var mouse = (MousePointerAccessor) client.mouseHandler;
        var window = client.getWindow();
        mouse.voidcraft$x(cursor.x() * window.getScreenWidth() / screen.width);
        mouse.voidcraft$y(cursor.y() * window.getScreenHeight() / screen.height);
    }

    private static EditBox field(Screen screen) {
        EditBox first = null;
        for (var child : screen.children()) {
            if (child instanceof EditBox box && box.isVisible() && box.active) {
                if (box.isFocused()) {
                    return box;
                }
                first = first == null ? box : first;
            }
        }
        return first;
    }

    private void type(Screen screen) {
        EditBox box = field(screen);
        if (box != null && screen.getFocused() != box) {
            screen.setFocused(box);
        }
        keyboard.show();
    }

    /** One tick: what is decided by a press. */
    void tick(Minecraft client, Screen screen, Sample input) {
        if (screen != owner) {
            begin(screen);
            if (screen instanceof ChatScreen) {
                keyboard.show();
            }
        }
        if (screen instanceof Settings settings && settings.capture(input)) {
            return;
        }
        int dx = held(LEFT) ? -1 : held(RIGHT) ? 1 : 0;
        int dy = held(UP) ? -1 : held(DOWN) ? 1 : 0;
        if (keyboard.open()) {
            int sx = dx != 0 ? dx : Math.abs(input.lx()) > .5 ? (int) Math.signum(input.lx()) : 0;
            int sy = dy != 0 ? dy : Math.abs(input.ly()) > .5 ? (int) Math.signum(input.ly()) : 0;
            boolean wide = Math.abs(input.lx()) >= Math.abs(input.ly());
            boolean move = step(wide || sy == 0 ? sx : 0, wide && sx != 0 ? 0 : sy);
            keyboard.tick(client, screen, move ? direction(0) : 0, move ? direction(1) : 0);
            return;
        }
        boolean move = step(dx, dx != 0 ? 0 : dy);
        if (dragging && !(button == 0 ? held(ACCEPT) : button == 1 ? held(SECONDARY) : held(AIM))) {
            dragging = false;
            screen.mouseReleased(cursor.x(), cursor.y(), button);
        }
        if (screen instanceof TacticalHoloScreen && wheel.tick(screen)) {
            return;
        }
        if (pressed(BACK)) {
            key(screen, GLFW_KEY_ESCAPE);
            return;
        }
        // Replacing a live container screen tears down its menu and server subscription.
        if (pressed(SETTINGS) && !(screen instanceof Settings) && !(screen instanceof AbstractContainerScreen<?>)) {
            client.setScreen(new Settings(screen));
            return;
        }
        if (pressed(TYPE)) {
            type(screen);
            return;
        }
        if (screen instanceof HelmConsoleScreen helm && helm.padFlight(input)) {
            return;
        }
        if (pressed(ORDERS) || pressed(TABLET)) {
            own(screen, pressed(ORDERS));
            return;
        }
        if (screen.getFocused() instanceof HoloDropdown dropdown && dropdown.isOpen() && move) {
            dropdown.keyPressed(dy < 0 || dx < 0 ? GLFW_KEY_UP : GLFW_KEY_DOWN, 0, 0);
            return;
        }
        travel(client, screen, move, dx, dy);
        if (!dragging) {
            click(client, screen);
        }
    }

    private int direction(int axis) {
        int dy = direction > 1 ? 1 : direction < -1 ? -1 : 0;
        return axis == 1 ? dy : direction - 3 * dy;
    }

    /** The D-pad and the bumpers. */
    private void travel(Minecraft client, Screen screen, boolean move, int dx, int dy) {
        int turn = (pressed(NEXT) ? 1 : 0) - (pressed(PREVIOUS) ? 1 : 0);
        if (screen instanceof PadPages pages) {
            int leaf = (pressed(ZOOM_IN) ? 1 : 0) - (pressed(ZOOM_OUT) ? 1 : 0);
            if (turn != 0) {
                pages.tab(turn);
                sound(client, 1.25f);
                return;
            }
            if (leaf != 0) {
                pages.leaf(leaf);
                sound(client, 1.25f);
                return;
            }
        } else if (turn != 0 && screen instanceof CreativeModeInventoryScreen creative) {
            tab(creative, turn);
            sound(client, 1.25f);
            return;
        }
        if (!move && turn == 0) {
            return;
        }
        List<Focus> items = controls(screen);
        if (items.isEmpty()) {
            key(screen, dx < 0 ? GLFW_KEY_LEFT : dx > 0 ? GLFW_KEY_RIGHT : dy < 0 ? GLFW_KEY_UP : GLFW_KEY_DOWN);
        } else if (turn != 0) {
            cursor.step(items, turn);
        } else {
            cursor.jump(items, dx, dy);
        }
        sound(client, 1.45f);
    }

    private static void tab(CreativeModeInventoryScreen screen, int by) {
        List<CreativeModeTab> tabs = CreativeModeTabs.tabs();
        int at = tabs.indexOf(CreativeTabAccessor.voidcraft$selected());
        CreativeModeTab next = tabs.get(Math.floorMod(at + by, tabs.size()));
        ((CreativeTabAccessor) screen).voidcraft$select(next);
        // The game's mods share its tab rows by pages. Turn to the page the chosen tab is on.
        if (screen instanceof CreativeGuiExtensions pages) {
            for (int i = 0; i < PAGES_AT_MOST && CreativeTabAccessor.voidcraft$selected() != next; i++) {
                pages.fabric_nextPage();
                ((CreativeTabAccessor) screen).voidcraft$select(next);
            }
        }
    }

    /** What Menu and Y do in this screen. */
    private void own(Screen screen, boolean orders) {
        if (screen instanceof TacticalHoloScreen) {
            key(screen, orders ? GLFW_KEY_O : GLFW_KEY_J);
        } else if (screen instanceof WarpPanelScreen warp && orders) {
            warp.watch();
        } else if (screen instanceof CaptainConsoleScreen) {
            key(screen, orders ? GLFW_KEY_W : GLFW_KEY_M);
        } else if (!orders && slot(screen) != null) {
            // What Shift and a click do with a mouse.
            Slot slot = slot(screen);
            ((ContainerFocusAccessor) screen).voidcraft$click(slot, slot.index, 0, ClickType.QUICK_MOVE);
        } else {
            key(screen, orders ? GLFW_KEY_ENTER : GLFW_KEY_TAB);
        }
    }

    /** The slot the cursor is on. Found here, not taken from the last picture, which the cursor may have left. */
    private Slot slot(Screen screen) {
        if (screen instanceof AbstractContainerScreen<?> menu && screen instanceof ContainerFocusAccessor origin) {
            double x = cursor.x() - origin.voidcraft$left();
            double y = cursor.y() - origin.voidcraft$top();
            for (Slot slot : menu.getMenu().slots) {
                if (slot.isActive() && x >= slot.x - 1 && x < slot.x + 17 && y >= slot.y - 1 && y < slot.y + 17) {
                    return slot;
                }
            }
        }
        return null;
    }

    private void click(Minecraft client, Screen screen) {
        // In Tactical the alternate button modifies a gun selection to open individual mounts.
        boolean alternate = pressed(SECONDARY) && !(screen instanceof TacticalHoloScreen);
        boolean middle = pressed(AIM);
        if (!pressed(ACCEPT) && !alternate && !middle) {
            return;
        }
        Focus area = screen instanceof FocusSurface custom ? custom.hologram() : null;
        if (middle && !(screen instanceof AbstractContainerScreen<?> && slot(screen) != null)) {
            // Outside an inventory there is nothing a third button does. It brings the cursor to the hologram.
            if (area != null) {
                cursor.place(area.cx(), area.cy());
            }
            return;
        }
        sound(client, .95f);
        cursor.arrive();
        pointer(client, screen);
        button = pressed(ACCEPT) ? 0 : alternate ? 1 : 2;
        dragging = true;
        screen.mouseClicked(cursor.x(), cursor.y(), button);
        if (client.screen != screen) {
            dragging = false;
        } else if (button == 0 && screen.getFocused() instanceof EditBox box
                && box.isMouseOver(cursor.x(), cursor.y())) {
            keyboard.show();
        }
    }

    void draw(Screen screen, GuiGraphics g, Font font) {
        if (owner != screen) {
            return;
        }
        g.pose().pushPose();
        // Above items, tooltips and the consoles' own sheets.
        g.pose().translate(0, 0, 500);
        if (wheel.open()) {
            wheel.draw(g, font);
        } else if (keyboard.open()) {
            keyboard.draw(screen, g, font);
        } else {
            if (!elsewhere(screen)) {
                boolean framed = focus != null && focus.width() < screen.width * .8;
                if (framed) {
                    PadArt.frame(g, shown[0] - 1, shown[1] - 1, shown[2] + 2, shown[3] + 2, press);
                }
                PadArt.cursor(g, cursor.x(), cursor.y(), snap, press, framed);
            }
            if (!(screen instanceof CaptainConsoleScreen)) {
                PadArt.hints(g, font, hints(screen), screen.width, screen.height);
            }
        }
        g.pose().popPose();
    }

    private static Component hints(Screen screen) {
        if (screen instanceof HelmConsoleScreen helm && helm.flightActive()) {
            return Component.translatable("voidcraft.pad.hints.helm", cap(ACCEPT), cap(TABLET), cap(BACK));
        } else if (screen instanceof TacticalHoloScreen) {
            return Component.translatable("voidcraft.pad.hints.tactical", cap(ACCEPT), cap(BACK), cap(TABLET),
                    cap(ORDERS), cap(TACTICAL_WHEEL), cap(TACTICAL_FIRE));
        } else if (screen instanceof PadPages) {
            return Component.translatable("voidcraft.pad.hints.pages", cap(ACCEPT), cap(BACK), cap(PREVIOUS),
                    cap(NEXT), cap(ZOOM_OUT), cap(ZOOM_IN));
        } else if (screen instanceof WarpPanelScreen) {
            return Component.translatable("voidcraft.pad.hints.warp", cap(ACCEPT), cap(BACK), cap(ORDERS));
        } else if (screen instanceof CreativeModeInventoryScreen) {
            return Component.translatable("voidcraft.pad.hints.creative", cap(ACCEPT), cap(SECONDARY), cap(TABLET),
                    cap(PREVIOUS), cap(NEXT), cap(BACK));
        } else if (screen instanceof AbstractContainerScreen<?> menu && !menu.getMenu().slots.isEmpty()) {
            return Component.translatable("voidcraft.pad.hints.inventory", cap(ACCEPT), cap(SECONDARY), cap(TABLET),
                    cap(BACK));
        } else if (screen instanceof AbstractContainerScreen<?>) {
            return Component.translatable("voidcraft.pad.hints.console", cap(ACCEPT), cap(BACK));
        }
        return Component.translatable("voidcraft.pad.hints.menu", cap(ACCEPT), cap(BACK), cap(SETTINGS));
    }
}
