package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.lumen.ChatLog;
import dev.voidcraft.client.lumen.LumenController;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Lumen's conversation as a panel (ADR-0136 D8): the player's words, Lumen's answers, every tool it asked for and what
 * the ship answered, in order, above one input line. Shared by the Computer Station's screen and the overlay that opens
 * over any console. Wrapped lines are kept until the log or the width changes, so a frame does not re-wrap the log.
 */
final class LumenChatPanel {

    /** The longest line the input takes. */
    static final int MAX_INPUT_CHARS = 1_000;

    private static final int LINE_HEIGHT = 10;
    private static final int INPUT_HEIGHT = 18;

    private final Font font;
    private final EditBox input;
    private int x;
    private int y;
    private int width;
    private int height;
    private int scroll;
    private long wrappedSerial = -1;
    private int wrappedWidth = -1;
    private List<Line> wrapped = List.of();

    private record Line(FormattedCharSequence text, int color) {
    }

    LumenChatPanel(Font font) {
        this.font = font;
        this.input = new EditBox(font, 0, 0, 10, INPUT_HEIGHT, Component.translatable("screen.voidcraft.lumen.input"));
        this.input.setMaxLength(MAX_INPUT_CHARS);
        this.input.setHint(Component.translatable("screen.voidcraft.lumen.hint"));
    }

    /** @return the input line, which the screen adds as its widget */
    EditBox input() {
        return input;
    }

    void layout(int left, int top, int panelWidth, int panelHeight) {
        this.x = left;
        this.y = top;
        this.width = panelWidth;
        this.height = panelHeight;
        input.setX(left + 6);
        input.setY(top + panelHeight - INPUT_HEIGHT - 6);
        input.setWidth(panelWidth - 12);
        wrappedWidth = -1;
    }

    /** Sends what was typed to Lumen. */
    void submit() {
        String text = input.getValue().strip();
        if (text.isEmpty()) {
            return;
        }
        input.setValue("");
        scroll = 0;
        LumenClient.get().touch();
        Optional<LumenController> controller = LumenClient.get().controller();
        controller.ifPresent(lumen -> lumen.submit(text, false));
    }

    void render(GuiGraphics graphics, String status) {
        HoloChrome.panel(graphics, x, y, width, height, HoloChrome.argb(0xFF, HoloChrome.CYAN));
        HoloChrome.glowText(graphics, font, Component.literal(status), x + 8, y + 6, HoloChrome.argb(0xFF,
                HoloChrome.hot(HoloChrome.CYAN, 0.3)));
        Optional<LumenController> controller = LumenClient.get().controller();
        if (controller.isEmpty()) {
            return;
        }
        ChatLog log = controller.get().log();
        int textWidth = width - 20;
        if (log.serial() != wrappedSerial || textWidth != wrappedWidth) {
            wrapped = wrap(log.entries(), textWidth);
            wrappedSerial = log.serial();
            wrappedWidth = textWidth;
        }
        int top = y + 20;
        int bottom = input.getY() - 4;
        int visible = Math.max(1, (bottom - top) / LINE_HEIGHT);
        int maxScroll = Math.max(0, wrapped.size() - visible);
        scroll = Math.min(scroll, maxScroll);
        int first = Math.max(0, wrapped.size() - visible - scroll);
        graphics.enableScissor(x + 4, top, x + width - 4, bottom);
        for (int i = first, row = 0; i < wrapped.size() && row < visible; i++, row++) {
            Line line = wrapped.get(i);
            graphics.drawString(font, line.text(), x + 10, top + row * LINE_HEIGHT, line.color(), false);
        }
        graphics.disableScissor();
        if (controller.get().busy()) {
            long dots = (System.currentTimeMillis() / 400) % 4;
            graphics.drawString(font, Component.translatable("screen.voidcraft.lumen.working")
                    .append(".".repeat((int) dots)), x + 10, bottom - LINE_HEIGHT + 1, 0xFF8FE8FF, false);
        }
    }

    boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX < x || mouseX > x + width || mouseY < y || mouseY > y + height) {
            return false;
        }
        scroll = Math.max(0, scroll + (delta > 0 ? 3 : -3));
        return true;
    }

    private List<Line> wrap(List<ChatLog.Entry> entries, int textWidth) {
        List<Line> lines = new ArrayList<>();
        for (ChatLog.Entry entry : entries) {
            int color = color(entry);
            String head = prefix(entry.kind()) + entry.text();
            for (FormattedCharSequence part : font.split(Component.literal(head), Math.max(40, textWidth))) {
                lines.add(new Line(part, color));
            }
            for (String detail : entry.detail()) {
                for (FormattedCharSequence part : font.split(Component.literal("   " + detail),
                        Math.max(40, textWidth))) {
                    lines.add(new Line(part, 0xFF8A9BA8));
                }
            }
            if (entry.kind() == ChatLog.Kind.LUMEN || entry.kind() == ChatLog.Kind.YOU) {
                lines.add(new Line(FormattedCharSequence.EMPTY, 0));
            }
        }
        return lines;
    }

    private static String prefix(ChatLog.Kind kind) {
        return switch (kind) {
            case YOU -> "> ";
            case LUMEN -> "";
            case TOOL -> "  ▶ ";
            case RESULT -> "  ◀ ";
            case NOTICE -> "  ";
            case ERROR -> "  ! ";
            case ANNOUNCEMENT -> "[SHIPWIDE] ";
            case ALERT -> "[ALERT] ";
        };
    }

    private static int color(ChatLog.Entry entry) {
        return switch (entry.kind()) {
            case YOU -> 0xFFEAF6FF;
            case LUMEN -> 0xFF7FE6FF;
            case TOOL -> 0xFF9AA8B4;
            case RESULT -> entry.text().contains(": Done") || entry.text().contains(": OK") ? 0xFF7CE38B
                    : 0xFFFFC266;
            case NOTICE -> 0xFFA9B8C4;
            case ERROR -> 0xFFFF6B6B;
            case ANNOUNCEMENT -> 0xFFFFD86B;
            case ALERT -> 0xFFFF9F43;
        };
    }
}
