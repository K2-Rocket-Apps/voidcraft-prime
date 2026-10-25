package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.client.menu.Box;
import dev.voidcraft.client.menu.MenuButtonPlacement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

/**
 * Puts the <b>Voidcraft</b> key on Minecraft's title screen and pause menu (Issue #526), through Fabric's screen
 * events: no mixin, and no dependency on Mod Menu, which ADR-0001 leaves out. The key opens the
 * {@link VoidcraftMenuScreen}, where Lumen is set up before a world is ever joined.
 *
 * <p>The key goes in the first free slot {@link MenuButtonPlacement} finds among the widgets already there. Another
 * mod may add its own after this one, so on the screen's first frame the key looks again, and moves clear of any widget
 * that has since appeared under it. The pause menu opened with F3+Esc shows no menu, and gets no key.
 */
public final class VoidcraftMenuRegistrations {

    /** The title screen's own text row at the bottom: the version and the copyright line. */
    static final int TITLE_RESERVED_ROWS = 12;

    private VoidcraftMenuRegistrations() {
    }

    /** Registers the key once, when the client starts. */
    public static void registerAll() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof TitleScreen) && !(screen instanceof PauseScreen)) {
                return;
            }
            List<AbstractWidget> widgets = Screens.getButtons(screen);
            if (widgets.isEmpty()) {
                return;
            }
            Optional<Box> slot = slot(screen, widgets, null);
            if (slot.isEmpty()) {
                return;
            }
            Box box = slot.get();
            VoidcraftMenuButton key = new VoidcraftMenuButton(box.x(), box.y(), box.width(), box.height(),
                    button -> client.setScreen(new VoidcraftMenuScreen(screen)));
            widgets.add(key);
            boolean[] checked = {false};
            ScreenEvents.beforeRender(screen).register((current, graphics, mouseX, mouseY, delta) -> {
                if (checked[0]) {
                    return;
                }
                checked[0] = true;
                List<AbstractWidget> now = Screens.getButtons(current);
                boolean crowded = now.stream().anyMatch(widget -> widget != key && widget.visible
                        && bounds(widget).crowds(bounds(key), 0));
                if (crowded) {
                    Optional<Box> moved = slot(current, now, key);
                    if (moved.isPresent()) {
                        key.setX(moved.get().x());
                        key.setY(moved.get().y());
                        key.setWidth(moved.get().width());
                    } else {
                        key.visible = false;
                    }
                }
            });
        });
    }

    private static Optional<Box> slot(Screen screen, List<AbstractWidget> widgets, AbstractWidget ours) {
        List<Box> taken = new ArrayList<>();
        for (AbstractWidget widget : widgets) {
            if (widget != ours && widget.visible) {
                taken.add(bounds(widget));
            }
        }
        int reserved = screen instanceof TitleScreen ? TITLE_RESERVED_ROWS : 0;
        return MenuButtonPlacement.place(screen.width, screen.height, taken, reserved);
    }

    private static Box bounds(AbstractWidget widget) {
        return new Box(widget.getX(), widget.getY(), Math.max(0, widget.getWidth()), Math.max(0, widget.getHeight()));
    }
}
