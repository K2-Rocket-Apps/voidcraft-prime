package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.client.lumen.ui.ComputerActivity;
import dev.voidcraft.client.lumen.ui.StationLayout;
import dev.voidcraft.client.menu.Box;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The header the Computer Station and the Lumen overlay share (Issue #526): the computer's name and its ship; its
 * status in one line; on the station, which consoles it is running; and a pill saying what it is doing now. Every line
 * is fitted to its width, and the whole text of a cut one is its tooltip.
 */
final class StationHeader {

    private final Font font;
    private final StationLayout layout;

    StationHeader(Font font, StationLayout layout) {
        this.font = font;
        this.layout = layout;
    }

    /**
     * @param graphics the surface
     * @param text where every line is drawn and remembered
     * @param activity what the computer is doing
     */
    void render(GuiGraphics graphics, UiText text, ComputerActivity activity) {
        LumenScreens.StationIdentity identity = LumenScreens.identity();
        String name = LumenScreens.computerName().toUpperCase(Locale.ROOT);
        String where = identity.shipName().map(ship -> ship.toUpperCase(Locale.ROOT))
                .orElse(Component.translatable(layout.consolesKey().isPresent() ? "screen.voidcraft.lumen.station"
                        : "screen.voidcraft.lumen.title_overlay").getString());
        Box line = layout.identity();
        UiText.Run first = text.glow(graphics, name, line.x(), line.y(), line.width(),
                HoloChrome.argb(0xFF, HoloChrome.hot(HoloChrome.CYAN, 0.3)));
        int rest = line.x() + first.width() + 6;
        if (rest < line.right() - 12) {
            text.draw(graphics, "·  " + where, rest, line.y(), line.right() - rest, 0xFF9FC6D6);
        }
        Box status = layout.status();
        text.draw(graphics, String.join("  ·  ", LumenScreens.statusParts()), status.x(), status.y(),
                status.width(), 0xFF8FA3B0);
        layout.running().ifPresent(row -> text.draw(graphics, identity.running().isEmpty()
                ? Component.translatable("screen.voidcraft.lumen.running.none").getString()
                : Component.translatable("screen.voidcraft.lumen.running", String.join(", ", identity.running()))
                        .getString(), row.x(), row.y(), row.width(),
                identity.running().isEmpty() ? 0xFF6F8796 : 0xFF9BE8AE));
        HoloChrome.rule(graphics, layout.panel().x() + 10, layout.conversation().y() - 6, layout.panel().width() - 20,
                HoloChrome.CYAN);
        pill(graphics, text, activity);
    }

    private void pill(GuiGraphics graphics, UiText text, ComputerActivity activity) {
        int colour = switch (activity) {
            case LISTENING -> 0x7CE38B;
            case THINKING -> HoloChrome.CYAN;
            case EXECUTING -> 0xFFC266;
            case SPEAKING -> 0xB89CFF;
            case IDLE -> 0x7F8E99;
        };
        String word = Component.translatable(activity.key()).getString();
        Box state = layout.state();
        if (activity != ComputerActivity.IDLE && !AccessibilityHolder.get().motionReduced()) {
            // A soft glow that breathes behind the pill while the computer is at work; still for reduced motion.
            double phase = (System.currentTimeMillis() % 1600L) / 1600.0;
            int alpha = (int) Math.round(0x10 + 0x28 * (0.5 + 0.5 * Math.sin(phase * 2.0 * Math.PI)));
            graphics.fill(state.x() - 2, state.y() - 2, state.right() + 2, state.bottom() + 2,
                    HoloChrome.argb(alpha, colour));
        }
        Component label = Component.literal(word);
        HoloChrome.pill(graphics, font, state.x(), state.y(), state.width(), label, colour);
        text.record(ConsoleChrome.fit(font, label, state.width() - 14).getString(), word, state.x() + 9,
                state.y() + 2, state.width() - 14);
    }

    /**
     * Shows the whole text of a cut header line, or the full status line, under the pointer.
     *
     * @param screen the screen
     * @param mouseX the pointer's x
     * @param mouseY the pointer's y
     * @param text the frame's lines
     */
    void tooltip(Screen screen, int mouseX, int mouseY, UiText text) {
        Optional<String> cut = text.cutUnder(mouseX, mouseY);
        if (cut.isPresent()) {
            screen.setTooltipForNextRenderPass(font.split(Component.literal(cut.get()), 260));
        } else if (layout.status().contains(mouseX, mouseY)) {
            screen.setTooltipForNextRenderPass(font.split(Component.literal(LumenScreens.statusLine()), 260));
        }
    }
}
