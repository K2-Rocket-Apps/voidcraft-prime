package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The warp drive's panel (Issue #43, ADR-0171 D9), opened over the Helm's, Engineering's or the Captain's console as
 * the star map is: the console's menu, seat and lease stay where they are on the server. It shows the crew's record of
 * the drive (lane, state, field, coil heat, the lane run, every check with its reason) and gives the orders that
 * console may give. Each key sends {@code /warp <order>}, the typed order, so a press and a typed line are one path;
 * the station pipeline and the warp runtime decide both. Nothing here predicts: every figure is the last record's.
 */
public final class WarpPanelScreen extends Screen {

    private static final int WIDTH = 330;
    private static final int HEIGHT = 236;
    private static final int CYAN = 0xFF7FE6FF;
    private static final int AMBER = 0xFFFFC24D;
    private static final int RED = 0xFFFF5A5A;
    private static final int GREEN = 0xFF7DFF9A;
    private static final int TEXT = 0xFFD8E8F0;
    private static final int DIM = 0xFF7A8C99;

    /** Which console the panel was opened from, so only that console's orders are offered. */
    public enum From { HELM, ENGINEERING, CAPTAIN }

    private final Screen console;
    private final From from;
    private int left;
    private int top;

    /**
     * @param console the console screen to return to
     * @param from which console it is
     */
    public WarpPanelScreen(Screen console, From from) {
        super(Component.translatable("voidcraft.warp.panel.title"));
        this.console = console;
        this.from = from;
    }

    @Override
    protected void init() {
        left = (width - WIDTH) / 2;
        top = (height - HEIGHT) / 2;
        List<Warp.Intent> orders = new ArrayList<>();
        switch (from) {
            case HELM -> orders.addAll(List.of(Warp.Intent.ARM, Warp.Intent.ENGAGE, Warp.Intent.ABORT,
                    Warp.Intent.RESUME, Warp.Intent.RETURN, Warp.Intent.CONFIRM));
            case ENGINEERING, CAPTAIN -> orders.addAll(List.of(Warp.Intent.CONFIRM, Warp.Intent.ABORT));
        }
        int keyWidth = 50;
        int gap = 3;
        int x = left + 10;
        int y = top + HEIGHT - 26;
        for (Warp.Intent intent : orders) {
            addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel."
                    + intent.word()), b -> order(intent)).bounds(x, y, keyWidth, 18).build());
            x += keyWidth + gap;
        }
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.close"),
                b -> onClose()).bounds(left + WIDTH - 52, top + 6, 44, 16)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.key.tooltip"))).build());
    }

    private void order(Warp.Intent intent) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand("warp " + intent.word());
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        WarpVisuals visuals = WarpClient.visuals();
        Warp.Progress p = visuals.current();
        int border = p.state() == Warp.State.DROPPING_OUT || p.refusal() != Warp.Refusal.NONE ? RED
                : p.state() == Warp.State.TRANSIT || p.state() == Warp.State.READY ? CYAN : AMBER;
        graphics.fill(left, top, left + WIDTH, top + HEIGHT, 0xE0000A18);
        graphics.renderOutline(left, top, WIDTH, HEIGHT, border);
        graphics.fill(left + 1, top + 1, left + WIDTH - 1, top + 26, 0x40206080);
        graphics.drawString(font, title, left + 10, top + 9, CYAN);
        int y = top + 32;
        if (p.state() == Warp.State.IDLE && p.request() == 0) {
            for (var line : font.split(Component.translatable("voidcraft.warp.panel.idle"), WIDTH - 20)) {
                graphics.drawString(font, line, left + 10, y, TEXT);
                y += font.lineHeight + 2;
            }
        } else {
            graphics.drawString(font, visuals.headline(), left + 10, y, border);
            y += font.lineHeight + 3;
            graphics.drawString(font, visuals.detail(), left + 10, y, TEXT);
            y += font.lineHeight + 8;
            y = bar(graphics, y, Component.translatable("voidcraft.warp.panel.field").getString(),
                    p.chargePermille() / 1000.0, CYAN);
            y = bar(graphics, y, Component.translatable("voidcraft.warp.panel.heat").getString(),
                    Math.min(1.0, p.coilHeatPermille() / 1000.0), p.coilHeatPermille() > 800 ? RED : AMBER);
            y = bar(graphics, y, Component.translatable("voidcraft.warp.panel.lane").getString(),
                    p.progressPermille() / 1000.0, GREEN);
            if (p.etaTicks() > 0) {
                graphics.drawString(font, (p.state() == Warp.State.TRANSIT ? "ARRIVAL IN " : "FULL IN ")
                        + WarpVisuals.time(p.etaTicks()), left + 10, y, TEXT);
                y += font.lineHeight + 4;
            }
            graphics.drawString(font, Component.translatable("voidcraft.warp.panel.checks"), left + 10, y, DIM);
            y += font.lineHeight + 2;
            int column = 0;
            int rowY = y;
            for (Warp.Check check : p.checks()) {
                int x = left + 10 + column * ((WIDTH - 20) / 2);
                String name = check.check().name().toLowerCase(Locale.ROOT).replace('_', ' ');
                graphics.drawString(font, (check.passes() ? "✔ " : "✕ ") + name, x, rowY,
                        check.passes() ? GREEN : RED);
                column++;
                if (column == 2) {
                    column = 0;
                    rowY += font.lineHeight + 1;
                }
                if (rowY > top + HEIGHT - 40) {
                    break;
                }
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private int bar(GuiGraphics graphics, int y, String label, double amount, int colour) {
        graphics.drawString(font, label, left + 10, y, DIM);
        int x0 = left + 80;
        int x1 = left + WIDTH - 50;
        graphics.fill(x0, y + 1, x1, y + 7, 0xFF203040);
        graphics.fill(x0, y + 1, x0 + (int) ((x1 - x0) * Math.max(0, Math.min(1, amount))), y + 7, colour);
        graphics.drawString(font, Math.round(amount * 100) + "%", x1 + 6, y, TEXT);
        return y + font.lineHeight + 4;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(console);
        }
    }
}
