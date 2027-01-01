package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.hint;
import static dev.voidcraft.client.gamepad.Pad.Action.*;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramView;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.model.transporter.TransporterHoloMode;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Local wrist display. Only the hull already visible to this client can be inspected. */
final class FieldGuide extends Screen implements FocusSurface {
    private final TransporterHologramView view = new TransporterHologramView();
    private final long opened = System.nanoTime();
    private boolean lab;
    private int mode;

    FieldGuide() {
        super(Component.literal("Voidcraft  /  Wrist display"));
    }

    @Override
    protected void init() {
        String[] names = {"Guide", "Ship Lab", "View", "Controls", "Close"};
        for (int i = 0; i < names.length; i++) {
            int tab = i;
            addRenderableWidget(Button.builder(Component.literal(names[i]), key -> {
                switch (tab) {
                    case 0 -> lab = false;
                    case 1 -> lab = true;
                    case 2 -> {
                        lab = true;
                        mode = (mode + 1) % TransporterHoloMode.values().length;
                    }
                    case 3 -> minecraft.setScreen(new Settings(this));
                    default -> onClose();
                }
            }).bounds(width / 2 - 150 + i * 60, 25, 58, 20).build());
        }
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float dt) {
        g.fill(5, 4, width - 5, height - 13, 0xef021523);
        g.drawCenteredString(font, "VOIDCRAFT    /    WRIST DISPLAY", width / 2, 10, 0xff9feaff);
        super.render(g, x, y, dt);
        if (!lab) {
            List<String> lines = List.of("01   LEFT STICK   Move    /    RIGHT STICK   Look",
                    hint(USE, "Use") + "  Use a station or sit     " + hint(ATTACK, "Attack") + "  Fire",
                    hint(INVENTORY, "E") + "  Inventory     " + hint(WRIST, "") + "  Wrist display",
                    "02   BRIDGE   Move focus with the D-pad",
                    hint(ACCEPT, "Click") + "  Open, then select     " + hint(BACK, "Esc") + "  Back",
                    hint(TYPE, "") + "  Type    " + hint(AIM, "") + "  Aim    Right stick  Orbit",
                    "03   HELM   Left stick steers, right strafes and rolls",
                    hint(LIFT, "") + " / " + hint(DESCEND, "") + "  Lift     Triggers  Thrust",
                    hint(WHEEL, "") + "  Hold for wheel    " + hint(COMMANDS, "") + "  Orders and stand");
            int line = 0;
            for (String text : lines) {
                g.drawString(font, text, width / 2 - 144, 55 + line * 15,
                        line++ % 3 == 0 ? 0xff68edff : 0xffcfdeed);
            }
            return;
        }
        var ship = ShieldImpactClientState.aboard(minecraft.player);
        if (ship.isEmpty()) {
            g.drawCenteredString(font, "Board a ship to inspect its hull", width / 2, height / 2, 0xffffc467);
            return;
        }
        Focus box = hologram();
        TransporterHoloMode style = TransporterHoloMode.values()[mode];
        view.draw(g, minecraft, ship.get(), new Rect(box.x(), box.y(), box.width(), box.height()),
                (System.nanoTime() - opened) / 1e9, AccessibilityHolder.get(), style, 0);
        var data = ShipSystemsClientState.projection(ship.get());
        String status = data.map(s -> "    " + s.components().size() + " systems    " + s.damagedBlocks()
                + " damaged blocks").orElse("    Awaiting systems report");
        g.drawCenteredString(font, style.name() + status, width / 2, height - 28, 0xffa6faff);
    }

    @Override
    public Focus hologram() {
        return lab ? new Focus(12, 50, width - 24, height - 83) : null;
    }

    @Override
    public void controls(List<Focus> targets) {
        if (lab) {
            targets.add(hologram());
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int key) {
        return lab && y > 50 && view.focusAt(x, y) || super.mouseClicked(x, y, key);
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
