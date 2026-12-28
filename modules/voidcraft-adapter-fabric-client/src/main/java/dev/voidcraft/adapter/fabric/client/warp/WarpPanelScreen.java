package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * The warp drive's panel (Issue #43, ADR-0171 D9), opened over the Helm's, Engineering's or the Captain's console as
 * the star map is: the console's menu, seat and lease stay where they are on the server. It shows the crew's record of
 * the drive (lane, state, field, coil heat, the lane run, every check with its reason) and gives the orders that
 * console may give. Each key sends {@code /warp <order>}, the typed order, so a press and a typed line are one path;
 * the station pipeline and the warp runtime decide both. Nothing here predicts: every figure is the last record's.
 *
 * <p>ADR-0171 Amendment 5: the panel also shows the emergency override (whether it is authorised, how many coils
 * work, what it overrides or would, and what physical limit still stops her), and the Captain's and the Helm's panels
 * carry the EMERGENCY WARP key. It must be held for {@link #HOLD_NANOS}, so it is never pressed by accident; letting go
 * sooner cancels it. It sends {@code /warp emergency}, and the server decides whether this seat may give it.</p>
 */
public final class WarpPanelScreen extends Screen {

    private static final int WIDTH = 330;
    private static final int HEIGHT = 296;
    private static final int MIN_HEIGHT = 236;
    /** How long the EMERGENCY WARP key must be held. */
    static final long HOLD_NANOS = 2_000_000_000L;
    private static final int EMERGENCY_KEY_WIDTH = 120;
    private static final int EMERGENCY_BOX = 58;
    private static final int CYAN = 0xFF7FE6FF;
    private static final int AMBER = 0xFFFFC24D;
    private static final int RED = 0xFFFF5A5A;
    private static final int GREEN = 0xFF7DFF9A;
    private static final int TEXT = 0xFFD8E8F0;
    private static final int DIM = 0xFF7A8C99;

    /** Which console the panel was opened from, so only that console's orders are offered. */
    public enum From { HELM, ENGINEERING, CAPTAIN }

    /** The ways she can go to warp, as this panel offers them. */
    private static final List<Warp.Intent> WAYS = List.of(Warp.Intent.NORMAL, Warp.Intent.TRANSWARP);
    private static final int KINDS_X = 96;
    private static final int KIND_WIDTH = 57;

    private final Screen console;
    private final From from;
    private int left;
    private int top;
    /** The panel's height: its full height, or as much as the window has (the checks list is cut first). */
    private int panelHeight = HEIGHT;
    private long holdStart = -1;
    private long sentAt = Long.MIN_VALUE;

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
        panelHeight = Math.max(MIN_HEIGHT, Math.min(HEIGHT, height - 8));
        left = (width - WIDTH) / 2;
        top = (height - panelHeight) / 2;
        List<Warp.Intent> orders = new ArrayList<>();
        switch (from) {
            case HELM -> orders.addAll(List.of(Warp.Intent.ARM, Warp.Intent.ENGAGE, Warp.Intent.ABORT,
                    Warp.Intent.RESUME, Warp.Intent.RETURN, Warp.Intent.CONFIRM));
            case ENGINEERING -> orders.addAll(List.of(Warp.Intent.CONFIRM, Warp.Intent.ABORT));
            // The Captain may engage only an emergency warp they authorised; the server refuses anything else.
            case CAPTAIN -> orders.addAll(List.of(Warp.Intent.CONFIRM, Warp.Intent.ENGAGE, Warp.Intent.ABORT));
        }
        if (from != From.ENGINEERING) {
            int at = left + KINDS_X;
            for (Warp.Intent way : WAYS) {
                addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.way."
                        + way.word()), b -> order(way)).bounds(at, top + 6, KIND_WIDTH, 16)
                        .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.way." + way.word()
                                + ".tooltip"))).build());
                at += KIND_WIDTH + 3;
            }
        }
        int keyWidth = 50;
        int gap = 3;
        int x = left + 10;
        int y = top + panelHeight - 26;
        for (Warp.Intent intent : orders) {
            addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel."
                    + intent.word()), b -> order(intent)).bounds(x, y, keyWidth, 18).build());
            x += keyWidth + gap;
        }
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.close"),
                b -> onClose()).bounds(left + WIDTH - 52, top + 6, 44, 16)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.key.tooltip"))).build());
    }

    private boolean emergencyKey() {
        return from != From.ENGINEERING;
    }

    private int keyX() {
        return left + WIDTH - 10 - EMERGENCY_KEY_WIDTH;
    }

    private int keyY() {
        return top + panelHeight - 26 - EMERGENCY_BOX + 34;
    }

    private boolean overKey(double mouseX, double mouseY) {
        return emergencyKey() && mouseX >= keyX() && mouseX < keyX() + EMERGENCY_KEY_WIDTH && mouseY >= keyY()
                && mouseY < keyY() + 18;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && overKey(mouseX, mouseY)) {
            holdStart = System.nanoTime();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && holdStart >= 0) {
            holdStart = -1;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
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
        graphics.fill(left, top, left + WIDTH, top + panelHeight, 0xE0000A18);
        graphics.renderOutline(left, top, WIDTH, panelHeight, border);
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
                String name = WarpVisuals.checkLabel(check.check(), check.passes());
                graphics.drawString(font, (check.passes() ? "✔ " : "✕ ") + name, x, rowY,
                        check.passes() ? GREEN : RED);
                column++;
                if (column == 2) {
                    column = 0;
                    rowY += font.lineHeight + 1;
                }
                if (rowY > top + panelHeight - 40 - EMERGENCY_BOX) {
                    break;
                }
            }
        }
        emergency(graphics, p, mouseX, mouseY);
        super.render(graphics, mouseX, mouseY, partialTick);
        for (int i = 0; from != From.ENGINEERING && i < WAYS.size(); i++) {
            if (WAYS.get(i).kind() == p.kind()) {
                graphics.renderOutline(left + KINDS_X + i * (KIND_WIDTH + 3) - 1, top + 5, KIND_WIDTH + 2, 18, GREEN);
            }
        }
    }

    /** The emergency override's box: its state, her coils, what it overrides, and the hold-to-authorise key. */
    private void emergency(GuiGraphics graphics, Warp.Progress p, int mouseX, int mouseY) {
        int x = left + 10;
        int y = top + panelHeight - 30 - EMERGENCY_BOX;
        boolean authorised = p.emergency();
        boolean possible = p.emergencyPossible();
        int colour = authorised ? RED : possible ? AMBER : DIM;
        graphics.fill(left + 6, y - 2, left + WIDTH - 6, y + EMERGENCY_BOX - 2, authorised ? 0x40601010 : 0x30201008);
        graphics.renderOutline(left + 6, y - 2, WIDTH - 12, EMERGENCY_BOX, colour);
        Component status = authorised ? Component.translatable("voidcraft.warp.panel.emergency.active")
                : possible ? Component.translatable("voidcraft.warp.panel.emergency.possible")
                : Component.translatable("voidcraft.warp.panel.emergency.blocked", p.emergencyBlock().text());
        graphics.drawString(font, font.plainSubstrByWidth(status.getString(), WIDTH - 20), x, y + 2, colour);
        int line = y + 2 + font.lineHeight + 2;
        if (p.coils() > 0) {
            graphics.drawString(font, Component.translatable("voidcraft.warp.panel.emergency.coils",
                    p.functionalCoils(), p.coils()), x, line, p.functionalCoils() > 0 ? TEXT : RED);
        }
        line += font.lineHeight + 2;
        if (!p.overridden().isEmpty()) {
            StringBuilder text = new StringBuilder(Component.translatable(authorised
                    ? "voidcraft.warp.panel.emergency.overriding"
                    : "voidcraft.warp.panel.emergency.would_override").getString()).append(": ");
            for (int i = 0; i < p.overridden().size(); i++) {
                text.append(i == 0 ? "" : ", ").append(p.overridden().get(i).text());
            }
            int room = emergencyKey() ? WIDTH - 30 - EMERGENCY_KEY_WIDTH : WIDTH - 20;
            List<FormattedCharSequence> lines = font.split(Component.literal(text.toString()),
                    room);
            for (int i = 0; i < Math.min(2, lines.size()); i++) {
                graphics.drawString(font, lines.get(i), x, line, AMBER);
                line += font.lineHeight + 1;
            }
        }
        if (!emergencyKey()) {
            return;
        }
        long now = System.nanoTime();
        double held = holdStart < 0 ? 0 : Math.min(1, (now - holdStart) / (double) HOLD_NANOS);
        if (held >= 1) {
            holdStart = -1;
            sentAt = now;
            order(Warp.Intent.EMERGENCY);
        }
        int kx = keyX();
        int ky = keyY();
        boolean hover = overKey(mouseX, mouseY);
        boolean justSent = now - sentAt < 1_500_000_000L;
        // A deliberate key: hazard red, and a fill that climbs while it is held.
        graphics.fill(kx, ky, kx + EMERGENCY_KEY_WIDTH, ky + 18, hover ? 0xC0401010 : 0xA0280808);
        graphics.fill(kx, ky, kx + (int) (EMERGENCY_KEY_WIDTH * held), ky + 18, 0xE0C02020);
        graphics.renderOutline(kx, ky, EMERGENCY_KEY_WIDTH, 18, justSent ? 0xFFFFFFFF : RED);
        String label = Component.translatable(held > 0 ? "voidcraft.warp.panel.emergency.arm"
                : "voidcraft.warp.panel.emergency").getString();
        graphics.drawCenteredString(font, label, kx + EMERGENCY_KEY_WIDTH / 2, ky + 5, 0xFFFFE0E0);
        if (hover && holdStart < 0) {
            graphics.renderTooltip(font, font.split(Component.translatable("voidcraft.warp.panel.emergency.tooltip"),
                    220), mouseX, mouseY);
        }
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

    /** The Warp camera's key works from the panel too: it puts the panel away and looks. */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (WarpCamera.isToggle(keyCode, scanCode)) {
            WarpCamera.toggle();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
