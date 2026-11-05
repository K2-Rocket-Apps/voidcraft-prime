package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.transporter.CommunicatorItem;
import dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

/**
 * The communicator's overlay (plan section 9.4, ADR-0152 Amendment 15): the paired ship, a status line ("IN RANGE · PAD
 * 2 FREE · PATH CLEAR" or the named fault), the cell, RECALL, DISTRESS, CANCEL, the two consent toggles and UNPAIR. It
 * decides nothing: every key is a {@code /transporter communicator} request for the communicator in hand, and the status
 * line is the server's, asked for when the overlay opens and once a second while it stays open.
 */
public final class CommunicatorScreen extends Screen {

    private static final int TEAL = 0x38E1FF;
    private static final int GREEN = 0x60EB82;
    private static final int AMBER = 0xFFB347;
    private static final int RED = 0xFF4D5E;
    private static final int GREY = 0x8A96A0;
    private static final int TEXT = 0xFFD8F4FF;
    private static final int DIM = 0xFF8FB4C4;
    private static final int WIDTH = 280;
    private static final int HEIGHT = 150;
    private static final int KEY = 14;

    private static volatile Optional<TransporterCommunicators.Status> status = Optional.empty();
    private static volatile long received;

    private long drawn = -1;
    private int ticks;

    /** Opens the overlay. */
    public CommunicatorScreen() {
        super(Component.translatable("screen.voidcraft.communicator.title"));
    }

    /**
     * What the server last said the communicator in hand shows.
     *
     * @param told its status, empty when it is not paired to this player
     */
    public static void told(Optional<TransporterCommunicators.Status> told) {
        status = told;
        received++;
    }

    /** Forgets the status, as a new connection must. */
    public static void reset() {
        status = Optional.empty();
        received++;
    }

    @Override
    protected void init() {
        int left = (width - WIDTH) / 2;
        int top = (height - HEIGHT) / 2;
        Optional<TransporterCommunicators.Status> now = status;
        int third = (WIDTH - 24) / 3;
        int row = top + HEIGHT - 2 * KEY - 14;
        key(left + 8, row, third, "screen.voidcraft.communicator.recall", "recall", GREEN, false);
        key(left + 12 + third, row, third, "screen.voidcraft.communicator.distress", "distress", RED, false);
        key(left + 16 + 2 * third, row, third, "screen.voidcraft.communicator.cancel", "cancel", GREY,
                now.map(TransporterCommunicators.Status::recalling).orElse(false));
        boolean standing = now.map(TransporterCommunicators.Status::standingConsent).orElse(false);
        boolean emergency = now.map(TransporterCommunicators.Status::emergencyConsent).orElse(true);
        int second = row + KEY + 4;
        key(left + 8, second, third, standing ? "screen.voidcraft.communicator.standing_on"
                : "screen.voidcraft.communicator.standing_off", "consent " + !standing + " " + emergency, TEAL,
                standing);
        key(left + 12 + third, second, third, emergency ? "screen.voidcraft.communicator.emergency_on"
                : "screen.voidcraft.communicator.emergency_off", "consent " + standing + " " + !emergency, TEAL,
                emergency);
        key(left + 16 + 2 * third, second, third, "screen.voidcraft.communicator.unpair", "unpair", AMBER, false);
        drawn = received;
    }

    private void key(int x, int y, int w, String label, String command, int accent, boolean selected) {
        addRenderableWidget(HoloButton.holo(Component.translatable(label), button -> send(command))
                .bounds(x, y, w, KEY).build().accent(accent).selected(selected));
    }

    private void send(String command) {
        Minecraft client = minecraft;
        if (client != null && client.player != null) {
            client.player.connection.sendCommand("transporter communicator " + command);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (ticks++ % 20 == 0) {
            send("status");
        }
        if (received != drawn) {
            rebuildWidgets();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int left = (width - WIDTH) / 2;
        int top = (height - HEIGHT) / 2;
        HoloChrome.panel(graphics, left, top, WIDTH, HEIGHT, HoloChrome.argb(0xFF, TEAL), true);
        graphics.drawString(font, title, left + 10, top + 8, HoloChrome.argb(0xFF, HoloChrome.hot(TEAL, 0.45)), false);
        Optional<TransporterCommunicators.Status> now = status;
        if (now.isEmpty()) {
            graphics.drawString(font, I18n.get("screen.voidcraft.communicator.unpaired"), left + 10, top + 26, DIM,
                    false);
        } else {
            TransporterCommunicators.Status value = now.get();
            graphics.drawString(font, I18n.get("screen.voidcraft.communicator.home", value.home()), left + 10,
                    top + 26, TEXT, false);
            String line;
            int colour;
            if (value.verdict().isPresent()) {
                line = I18n.get(value.verdict().get().translationKey());
                colour = HoloChrome.argb(0xFF, value.recalling() ? AMBER : RED);
            } else {
                line = I18n.get("screen.voidcraft.communicator.clear", value.rangeMetres(), value.padsFree());
                colour = HoloChrome.argb(0xFF, GREEN);
            }
            graphics.drawString(font, font.plainSubstrByWidth(line, WIDTH - 20), left + 10, top + 40, colour, false);
            String cell = I18n.get("screen.voidcraft.communicator.cell", value.charges(), CommunicatorItem.CELL);
            if (value.recalling()) {
                cell += "  " + I18n.get("screen.voidcraft.communicator.recalling");
            }
            graphics.drawString(font, cell, left + 10, top + 54, value.charges() > 0 ? DIM
                    : HoloChrome.argb(0xFF, AMBER), false);
            HoloChrome.bar(graphics, left + 10, top + 66, WIDTH - 20, 3,
                    (WIDTH - 22) * value.charges() / CommunicatorItem.CELL, HoloChrome.argb(0xD0, TEAL));
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
