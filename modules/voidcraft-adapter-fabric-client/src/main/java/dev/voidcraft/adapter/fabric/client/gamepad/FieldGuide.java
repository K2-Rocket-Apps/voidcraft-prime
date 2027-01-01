package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramView;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.gamepad.Pad.Action;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.model.transporter.TransporterHoloMode;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Local wrist display: what every button does here, and the hull underfoot. Shows only what this client can see. */
final class FieldGuide extends Screen implements FocusSurface, PadPages {
    private static final String[] TABS = {"foot", "seat", "menus", "lab", "settings", "close"};
    private static final int LAB = 3;
    /** Which part of the pad's bindings each of the first tabs explains. */
    private static final int[] SCOPES = {1, 2, 0};
    private static final int[] LEFT = {15, 4, 6, 9, 11, 14, 12, 13};
    private static final int[] RIGHT = {16, 5, 7, 3, 2, 1, 0, 10};
    private static final int TOP = 44;
    private static final int WIDE = 400;

    private final TransporterHologramView view = new TransporterHologramView();
    private final long opened = System.nanoTime();
    private int tab;
    private int mode;

    FieldGuide() {
        super(Component.translatable("voidcraft.pad.guide"));
    }

    @Override
    protected void init() {
        int across = Math.min(width - 16, 520);
        int each = across / TABS.length;
        for (int i = 0; i < TABS.length; i++) {
            int to = i;
            addRenderableWidget(new PadKey(width / 2 - across / 2 + i * each, 23, each - 3, 17,
                    Component.translatable("voidcraft.pad.guide." + TABS[i]), () -> CommonComponents.EMPTY, -1,
                    i == tab, () -> open(to)));
        }
    }

    private void open(int to) {
        if (to == LAB + 1) {
            minecraft.setScreen(new Settings(this));
        } else if (to == LAB + 2) {
            onClose();
        } else {
            tab = to;
            rebuildWidgets();
        }
    }

    @Override
    public void tab(int by) {
        open(Math.floorMod(tab + by, LAB + 1));
    }

    /** In the lab the triggers zoom; on the pages there is nothing to turn. */
    @Override
    public void leaf(int by) {
        if (tab == LAB) {
            view.wheel(by);
        }
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float dt) {
        PadArt.panel(g, 4, 3, width - 8, height - 23, .93, .9);
        PadArt.words(g, font, getTitle(), width / 2.0, 13, width - 20, 1, PadArt.ACCENT);
        super.render(g, x, y, dt);
        if (tab == LAB) {
            lab(g);
        } else {
            guide(g);
        }
    }

    private void guide(GuiGraphics g) {
        int across = Math.min(width - 40, 740);
        double left = width / 2.0 - across / 2.0;
        double tall = height - 24 - TOP - 16;
        boolean wide = width >= WIDE;
        double column = wide ? across * .27 : across * .5 - 4;
        double size = Math.min(across * .46, (tall - 6) / .72);
        double px = width / 2.0;
        double py = TOP + tall / 2;
        if (wide) {
            PadArt.body(g, px - size / 2, py - size * .36, size, Gamepad.shownLayout(), Gamepad.live(), -1);
        }
        for (int side = 0; side < 2; side++) {
            int[] buttons = side == 0 ? LEFT : RIGHT;
            double pitch = Math.min(32, tall / buttons.length);
            double from = TOP + (tall - pitch * buttons.length) / 2 + pitch / 2;
            for (int i = 0; i < buttons.length; i++) {
                Action action = doing(SCOPES[tab], buttons[i]);
                if (action == null) {
                    continue;
                }
                double y = from + i * pitch;
                double x = side == 0 ? left : left + across - column;
                if (wide) {
                    float[] at = PadArt.place(Gamepad.shownLayout(), buttons[i]);
                    callout(g, side == 0 ? x + column + 3 : x - 3, y, px + at[0] * size / 100,
                            py + at[1] * size / 100);
                }
                double icon = Math.min(20, pitch - 2);
                double ix = side == 0 ? x + column - icon / 2 : x + icon / 2;
                PadArt.button(g, Gamepad.shownLayout(), buttons[i], ix, y, icon);
                PadArt.fitted(g, font, Settings.action(action), side == 0 ? ix - icon / 2 - 4 : ix + icon / 2 + 4,
                        y - 4, column - icon - 6, side == 0 ? 1 : -1, PadArt.WHITE);
            }
        }
        PadArt.words(g, font, Component.translatable("voidcraft.pad.guide." + TABS[tab] + ".sticks"), px,
                height - 32, across, .85, PadArt.GOLD);
    }

    /** What this cap does there, by the player's own bindings. */
    private static Action doing(int scope, int button) {
        for (Action action : Action.values()) {
            if (action.scope == scope && Gamepad.profile().physical(action) == button) {
                return action;
            }
        }
        return null;
    }

    /** Level out from the words, then straight to the button, where it ends in a point. */
    private static void callout(GuiGraphics g, double x, double y, double toX, double toY) {
        double bend = x + (toX - x) * .28;
        line(g, x, y, bend, y);
        line(g, bend, y, toX, toY);
        g.fill((int) Math.round(toX) - 1, (int) Math.round(toY) - 1, (int) Math.round(toX) + 1,
                (int) Math.round(toY) + 1, PadArt.WHITE);
    }

    private static void line(GuiGraphics g, double x0, double y0, double x1, double y1) {
        g.pose().pushPose();
        g.pose().translate(x0, y0, 0);
        g.pose().mulPose(com.mojang.math.Axis.ZP.rotation((float) Math.atan2(y1 - y0, x1 - x0)));
        g.pose().scale(1, .5f, 1);
        g.fill(0, 0, (int) Math.hypot(x1 - x0, y1 - y0), 1, 0x804FE0FF);
        g.pose().popPose();
    }

    private void lab(GuiGraphics g) {
        var ship = ShieldImpactClientState.aboard(minecraft.player);
        if (ship.isEmpty()) {
            PadArt.words(g, font, Component.translatable("voidcraft.pad.lab.none"), width / 2.0, height / 2.0,
                    width - 40, 1, PadArt.GOLD);
            return;
        }
        Focus box = hologram();
        TransporterHoloMode style = TransporterHoloMode.values()[mode];
        view.draw(g, minecraft, ship.get(), new Rect(box.x(), box.y(), box.width(), box.height()),
                (System.nanoTime() - opened) / 1e9, AccessibilityHolder.get(), style, 0);
        Component kind = Component.translatable("voidcraft.pad.lab." + style.name().toLowerCase(Locale.ROOT));
        Component status = ShipSystemsClientState.projection(ship.get())
                .map(s -> Component.translatable("voidcraft.pad.lab.status", kind, s.components().size(),
                        s.damagedBlocks()))
                .orElse(Component.translatable("voidcraft.pad.lab.waiting", kind));
        PadArt.words(g, font, status, width / 2.0, height - 32, width - 40, 1, PadArt.WHITE);
    }

    @Override
    public Focus hologram() {
        return tab == LAB ? new Focus(12, TOP, width - 24, height - TOP - 40) : null;
    }

    @Override
    public void controls(List<Focus> targets) {
        if (tab == LAB) {
            targets.add(hologram());
        }
    }

    /** A click on the hull looks closer at that block, one of any other button shows it another way. */
    @Override
    public boolean mouseClicked(double x, double y, int key) {
        if (tab == LAB && y > TOP) {
            if (key != 0) {
                mode = (mode + 1) % TransporterHoloMode.values().length;
                return true;
            }
            return view.focusAt(x, y);
        }
        return super.mouseClicked(x, y, key);
    }

    @Override
    public boolean mouseDragged(double x, double y, int key, double dx, double dy) {
        view.orbit(dx * .012, dy * .012);
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scroll) {
        view.wheel(scroll);
        return true;
    }

    @Override
    public void removed() {
        view.close();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
