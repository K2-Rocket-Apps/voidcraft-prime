package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.menu.HoloTextField;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.client.lumen.ChatLog;
import dev.voidcraft.client.lumen.LumenController;
import dev.voidcraft.client.lumen.ui.ChatItems;
import dev.voidcraft.client.menu.Box;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Lumen's conversation as a panel (ADR-0136 D8, Issue #526), shared by the Computer Station's screen and the overlay
 * that opens over any console: the conversation above one input line.
 *
 * <p>What was said reads as a conversation: each message under its speaker's name, in a gutter of its own. What the
 * computer did along the way is one line each, "autopilot order · follow, 80" and the ship's word for how it went,
 * which opens to the arguments and the ship's whole answer when clicked. A notice or an error is its first line, with
 * the rest behind the same click ({@link ChatItems}). Nothing long, raw or technical is shown until it is asked for.
 *
 * <p>Laid out once per change (a new entry, a width, an item opened or closed), never per frame. While the player reads
 * back, new lines do not move what they are reading.
 */
final class LumenChatPanel {

    /** The longest line the input takes. */
    static final int MAX_INPUT_CHARS = 1_000;

    /** The most detail lines one opened item shows. */
    static final int MAX_DETAIL_LINES = 60;

    private static final int LINE = 10;
    private static final int GAP = 5;
    private static final int CHEVRON = 9;

    private static final int YOU = 0xFFEAF6FF;
    private static final int LUMEN = 0xFFBFF4FF;
    private static final int LABEL_YOU = 0xFF7F9AAB;
    private static final int LABEL_LUMEN = 0xFF38E1FF;
    private static final int ACTIVITY = 0xFF8FA3B0;
    private static final int DETAIL = 0xFF75889A;
    private static final int NOTICE = 0xFFA9B8C4;
    private static final int ERROR = 0xFFFF8A80;
    private static final int GOOD = 0xFF7CE38B;
    private static final int REFUSED = 0xFFFFC266;
    private static final int PENDING = 0xFF7FE6FF;
    private static final int SHIPWIDE = 0xFFFFD86B;
    private static final int ALERT = 0xFFFF9F43;

    /** One laid-out line, in conversation pixels from the top of the log. */
    private record Row(int y, int x, int maxWidth, String text, int argb, int item, boolean chevron, boolean open) {
    }

    private final Font font;
    private final HoloTextField input;
    private final Map<Long, Boolean> chosen = new HashMap<>();
    private Box area = new Box(0, 0, 10, 10);
    private List<ChatItems.Item> items = List.of();
    private List<Row> rows = List.of();
    private int height;
    private ChatLog builtLog;
    private long builtSerial = -1;
    private int builtWidth = -1;
    private boolean builtBanner;
    private String builtName = "";
    private int builtChoices = -1;
    private int choices;
    private int fromBottom;

    LumenChatPanel(Font font) {
        this.font = font;
        this.input = new HoloTextField(font, 0, 0, 10, 18, Component.translatable("screen.voidcraft.lumen.input"));
        this.input.setMaxLength(MAX_INPUT_CHARS);
        this.input.setHint(Component.translatable("screen.voidcraft.lumen.hint"));
    }

    /** @return the input line, which the screen adds as its widget */
    HoloTextField input() {
        return input;
    }

    /**
     * @param conversation where the conversation goes
     * @param inputLine where the input line goes
     */
    void layout(Box conversation, Box inputLine) {
        this.area = conversation;
        input.setX(inputLine.x());
        input.setY(inputLine.y());
        input.setWidth(inputLine.width());
        builtWidth = -1;
    }

    /** Sends what was typed to Lumen. */
    void submit() {
        String text = input.getValue().strip();
        if (text.isEmpty()) {
            return;
        }
        input.setValue("");
        fromBottom = 0;
        LumenClient.get().touch();
        Optional<LumenController> controller = LumenClient.get().controller();
        controller.ifPresent(lumen -> lumen.submit(text, false));
    }

    /** @return the conversation as it reads now, for the screen's activity indicator */
    List<ChatItems.Item> items() {
        return items;
    }

    /**
     * Draws the conversation.
     *
     * @param graphics the surface
     * @param text where every line is drawn and remembered
     */
    void render(GuiGraphics graphics, UiText text) {
        HoloChrome.card(graphics, font, area.x(), area.y(), area.width(), area.height(), null, HoloChrome.CYAN);
        Optional<LumenController> controller = LumenClient.get().controller();
        boolean banner = LumenScreens.aiOff();
        rebuild(controller.map(lumen -> lumen.log()), banner);
        Box log = logArea(banner);
        if (banner) {
            banner(graphics, text);
        }
        if (controller.isEmpty() || rows.isEmpty()) {
            String empty = Component.translatable(controller.isEmpty() ? "screen.voidcraft.lumen.no_world"
                    : "screen.voidcraft.lumen.empty").getString();
            int y = log.y() + 6;
            for (String line : UiText.wrap(font, empty, log.width() - 16)) {
                text.draw(graphics, line, log.x() + 8, y, log.width() - 16, NOTICE);
                y += LINE;
            }
            return;
        }
        int top = top(log);
        graphics.enableScissor(log.x(), log.y(), log.right(), log.bottom());
        for (Row row : rows) {
            int y = log.y() + row.y() - top;
            if (y + LINE <= log.y() || y >= log.bottom()) {
                continue;
            }
            boolean whole = y >= log.y() && y + font.lineHeight <= log.bottom();
            if (row.chevron()) {
                chevron(graphics, row.x() - CHEVRON, y + 1, row.open(), row.argb());
            }
            if (whole) {
                text.draw(graphics, row.text(), row.x(), y, row.maxWidth(), row.argb());
            } else {
                graphics.drawString(font, UiText.fit(font, row.text(), row.maxWidth()), row.x(), y, row.argb(),
                        false);
            }
        }
        graphics.disableScissor();
        scrollbar(graphics, log);
    }

    private void banner(GuiGraphics graphics, UiText text) {
        int x = area.x() + 8;
        int width = area.width() - 16;
        HoloChrome.band(graphics, x, area.y() + 5, width, bannerHeight() - 6, 0xFFC266);
        int y = area.y() + 7;
        for (String line : bannerLines(width - 8)) {
            text.draw(graphics, line, x + 4, y, width - 8, 0xFFFFD9A0);
            y += LINE;
        }
    }

    private List<String> bannerLines(int width) {
        return UiText.wrap(font, Component.translatable("screen.voidcraft.lumen.setup_hint").getString(), width);
    }

    private int bannerHeight() {
        return bannerLines(area.width() - 24).size() * LINE + 10;
    }

    private Box logArea(boolean banner) {
        int skip = banner ? bannerHeight() : 0;
        return new Box(area.x() + 2, area.y() + 3 + skip, area.width() - 4, Math.max(LINE, area.height() - 6 - skip));
    }

    private int top(Box log) {
        int max = Math.max(0, height - log.height());
        fromBottom = Math.max(0, Math.min(fromBottom, max));
        return max - fromBottom;
    }

    private void scrollbar(GuiGraphics graphics, Box log) {
        if (height <= log.height()) {
            return;
        }
        int track = log.height();
        int thumb = Math.max(10, track * log.height() / height);
        int max = height - log.height();
        int y = log.y() + (track - thumb) * (max - fromBottom) / max;
        graphics.fill(log.right() - 3, log.y(), log.right() - 1, log.bottom(), HoloChrome.argb(0x30, HoloChrome.CYAN));
        graphics.fill(log.right() - 3, y, log.right() - 1, y + thumb, HoloChrome.argb(0xC0, HoloChrome.CYAN));
    }

    private void chevron(GuiGraphics graphics, int x, int y, boolean open, int argb) {
        int colour = HoloChrome.argb(0xFF, HoloChrome.hot(argb & 0xFFFFFF, 0.2));
        for (int step = 0; step < 4; step++) {
            if (open) {
                graphics.fill(x + step, y + 2 + step, x + 7 - step, y + 3 + step, colour);
            } else {
                graphics.fill(x + 1 + step, y + step, x + 2 + step, y + 7 - step, colour);
            }
        }
    }

    boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!area.contains(mouseX, mouseY)) {
            return false;
        }
        fromBottom = Math.max(0, fromBottom + (delta > 0 ? 3 * LINE : -3 * LINE));
        return true;
    }

    /**
     * Opens or closes the item whose headline was clicked.
     *
     * @param mouseX the pointer's x
     * @param mouseY the pointer's y
     * @return whether the click opened or closed something
     */
    boolean mouseClicked(double mouseX, double mouseY) {
        Box log = logArea(LumenScreens.aiOff());
        if (!log.contains(mouseX, mouseY)) {
            return false;
        }
        int top = top(log);
        for (Row row : rows) {
            int y = log.y() + row.y() - top;
            if (row.chevron() && mouseY >= y - 1 && mouseY < y + LINE) {
                ChatItems.Item item = items.get(row.item());
                chosen.put(item.serial(), !open(item));
                choices++;
                return true;
            }
        }
        return false;
    }

    private boolean open(ChatItems.Item item) {
        return chosen.getOrDefault(item.serial(), item.open());
    }

    private void rebuild(Optional<ChatLog> log, boolean banner) {
        long serial = log.map(ChatLog::serial).orElse(-1L);
        String name = LumenScreens.computerName();
        ChatLog current = log.orElse(null);
        if (current != builtLog) {
            // Another ship's computer, with a conversation of its own: what was opened on the last one means nothing.
            builtLog = current;
            chosen.clear();
            fromBottom = 0;
            builtSerial = -1;
        }
        if (serial == builtSerial && area.width() == builtWidth && banner == builtBanner && name.equals(builtName)
                && choices == builtChoices) {
            return;
        }
        int oldHeight = height;
        items = log.map(chat -> ChatItems.of(chat.entries())).orElse(List.of());
        builtSerial = serial;
        builtWidth = area.width();
        builtBanner = banner;
        builtName = name;
        builtChoices = choices;
        layoutRows(name);
        if (fromBottom > 0 && height > oldHeight) {
            // Reading back: keep the lines the player is reading where they are.
            fromBottom += height - oldHeight;
        }
    }

    private void layoutRows(String name) {
        Box log = logArea(builtBanner);
        String computer = name.toUpperCase(Locale.ROOT);
        String you = Component.translatable("screen.voidcraft.lumen.speaker.you").getString();
        String shipwide = Component.translatable("screen.voidcraft.lumen.speaker.shipwide").getString();
        String alert = Component.translatable("screen.voidcraft.lumen.speaker.alert").getString();
        String error = Component.translatable("screen.voidcraft.lumen.speaker.error").getString();
        int gutter = Math.min(64, Math.max(30, 8 + Math.max(Math.max(font.width(you), font.width(computer)),
                Math.max(font.width(shipwide), Math.max(font.width(alert), font.width(error))))));
        int x = log.x() + 6;
        int body = x + gutter;
        int bodyWidth = log.right() - 6 - body;
        List<Row> laid = new ArrayList<>();
        int y = 4;
        ChatItems.Kind last = null;
        for (int index = 0; index < items.size(); index++) {
            ChatItems.Item item = items.get(index);
            boolean quiet = item.kind() == ChatItems.Kind.ACTIVITY || item.kind() == ChatItems.Kind.NOTICE;
            if (last != null) {
                boolean bothQuiet = quiet && (last == ChatItems.Kind.ACTIVITY || last == ChatItems.Kind.NOTICE);
                y += bothQuiet ? 1 : GAP;
            }
            switch (item.kind()) {
                case YOU -> y = said(laid, index, y, x, gutter, body, bodyWidth, you, LABEL_YOU, item.headline(), YOU);
                case LUMEN -> y = said(laid, index, y, x, gutter, body, bodyWidth, computer, LABEL_LUMEN,
                        item.headline(), LUMEN);
                case ANNOUNCEMENT -> y = said(laid, index, y, x, gutter, body, bodyWidth, shipwide, SHIPWIDE,
                        item.headline(), SHIPWIDE);
                case ALERT -> y = said(laid, index, y, x, gutter, body, bodyWidth, alert, ALERT, item.headline(),
                        ALERT);
                case ERROR -> {
                    laid.add(new Row(y, x, gutter - 6, error, ERROR, index, false, false));
                    y = folded(laid, index, item, y, body, bodyWidth, ERROR);
                }
                case ACTIVITY -> y = activity(laid, index, item, y, body, bodyWidth);
                case NOTICE -> y = folded(laid, index, item, y, body, bodyWidth, NOTICE);
                default -> { }
            }
            last = item.kind();
        }
        rows = List.copyOf(laid);
        height = y + 4;
    }

    private int said(List<Row> laid, int index, int y, int x, int gutter, int body, int width, String speaker,
            int speakerColour, String text, int colour) {
        laid.add(new Row(y, x, gutter - 6, speaker, speakerColour, index, false, false));
        for (String line : UiText.wrap(font, text, width)) {
            laid.add(new Row(y, body, width, line, colour, index, false, false));
            y += LINE;
        }
        return y;
    }

    private int activity(List<Row> laid, int index, ChatItems.Item item, int y, int body, int width) {
        boolean open = open(item);
        int x = body + CHEVRON;
        int textWidth = width - CHEVRON;
        String word = switch (item.outcome()) {
            case PENDING -> Component.translatable("screen.voidcraft.lumen.outcome.pending").getString();
            case FAILED -> Component.translatable("screen.voidcraft.lumen.outcome.failed").getString();
            default -> item.outcomeWord();
        };
        int colour = switch (item.outcome()) {
            case DONE -> GOOD;
            case REFUSED -> REFUSED;
            case FAILED -> ERROR;
            default -> PENDING;
        };
        String outcome = word.isEmpty() ? "" : "→ " + word;
        int outcomeWidth = outcome.isEmpty() ? 0 : font.width(outcome) + 6;
        String summary = UiText.fit(font, item.headline(), Math.max(20, textWidth - outcomeWidth));
        laid.add(new Row(y, x, Math.max(20, textWidth - outcomeWidth), item.headline(), ACTIVITY, index,
                item.expandable(), open));
        if (!outcome.isEmpty()) {
            laid.add(new Row(y, x + font.width(summary) + 6, outcomeWidth, outcome, colour, index, false, false));
        }
        y += LINE;
        if (!item.note().isEmpty()) {
            for (String line : UiText.wrap(font, item.note(), textWidth)) {
                laid.add(new Row(y, x, textWidth, line, REFUSED & 0xD0FFFFFF, index, false, false));
                y += LINE;
            }
        }
        return open ? detail(laid, index, item, y, x + 4, textWidth - 4) : y;
    }

    private int folded(List<Row> laid, int index, ChatItems.Item item, int y, int body, int width, int colour) {
        boolean open = open(item);
        int x = item.expandable() ? body + CHEVRON : body;
        int textWidth = item.expandable() ? width - CHEVRON : width;
        List<String> lines = UiText.wrap(font, item.headline(), textWidth);
        for (int line = 0; line < lines.size(); line++) {
            laid.add(new Row(y, x, textWidth, lines.get(line), colour, index, line == 0 && item.expandable(), open));
            y += LINE;
        }
        return open ? detail(laid, index, item, y, x + 4, textWidth - 4) : y;
    }

    private int detail(List<Row> laid, int index, ChatItems.Item item, int y, int x, int width) {
        int shown = 0;
        for (String raw : item.detail()) {
            for (String line : UiText.wrap(font, raw.replace("\t", "  "), width)) {
                if (shown++ >= MAX_DETAIL_LINES) {
                    laid.add(new Row(y, x, width, Component.translatable("screen.voidcraft.lumen.detail_more")
                            .getString(), DETAIL, index, false, false));
                    return y + LINE;
                }
                laid.add(new Row(y, x, width, line, DETAIL, index, false, false));
                y += LINE;
            }
        }
        return y;
    }
}
