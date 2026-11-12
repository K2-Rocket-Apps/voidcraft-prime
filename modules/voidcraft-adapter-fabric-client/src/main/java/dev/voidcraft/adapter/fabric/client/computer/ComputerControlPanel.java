package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.client.lumen.ChatLog;
import dev.voidcraft.client.lumen.console.ResultText;
import dev.voidcraft.client.menu.Box;
import dev.voidcraft.contract.computer.LumenConsole;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/**
 * The Computer Station's consoles (ADR-0137 D3, ADR-0141 D3), a card beside the conversation that the station's header
 * key folds away (Issue #526): each console, who has its controls (free, the computer, a crew member by name, the
 * ship's automation, the Captain), and a key that hands it to the computer or takes it back, with no model involved.
 *
 * <p>It reads the consoles the server lists in the catalog, the same list the model is told, and asks for a fresh one
 * every few seconds while it is open. Its keys call exactly what Lumen's {@code computer_take_control} and
 * {@code computer_release_control} do, through the same server checks: an explicit take stands the ship's automation
 * down, as a crew member's key press would, and a console a crew member sits at offers no key at all.
 */
final class ComputerControlPanel {

    /** How often the panel asks for a fresh catalog, while open. */
    static final long REFRESH_MILLIS = 2_000;

    private static final int ROW_HEIGHT = 24;
    private static final int FIRST_ROW = 9;
    private static final int KEY_WIDTH = 58;
    private static final int KEY_HEIGHT = 14;

    private final Font font;
    private long lastAsked = Long.MIN_VALUE / 2;
    private int x;
    private int y;
    private int width;
    private int height;

    ComputerControlPanel(Font font) {
        this.font = font;
    }

    /**
     * @param bounds where the panel goes
     */
    void layout(Box bounds) {
        this.x = bounds.x();
        this.y = bounds.y();
        this.width = bounds.width();
        this.height = bounds.height();
    }

    void tick() {
        long now = System.currentTimeMillis();
        if (now - lastAsked >= REFRESH_MILLIS) {
            lastAsked = now;
            LumenClient.get().wantCatalog();
        }
    }

    private static List<LumenConsole> rows() {
        return LumenClient.get().catalog().consoles();
    }

    /**
     * Draws the panel as a card beside the conversation: each console's name and who has it, with its key.
     *
     * @param graphics the surface
     * @param mouseX the pointer's x
     * @param mouseY the pointer's y
     * @param text where every line is drawn and remembered
     */
    void render(GuiGraphics graphics, int mouseX, int mouseY, UiText text) {
        Component heading = Component.translatable("screen.voidcraft.computer.consoles");
        HoloChrome.card(graphics, font, x, y, width, height, heading, HoloChrome.CYAN);
        text.record(ConsoleChrome.fit(font, heading, width - 14).getString(), heading.getString(), x + 9, y - 3,
                width - 14);
        List<LumenConsole> rows = rows();
        if (rows.isEmpty()) {
            String said = Component.translatable(LumenClient.get().view().aboard()
                    ? "screen.voidcraft.computer.asking" : "screen.voidcraft.lumen.status.not_aboard").getString();
            int line = y + 12;
            for (String part : UiText.wrap(font, said, width - 16)) {
                text.draw(graphics, part, x + 8, line, width - 16, 0xFF7F8E99);
                line += 10;
            }
            return;
        }
        int top = y + FIRST_ROW;
        int keyX = x + width - KEY_WIDTH - 6;
        int nameWidth = keyX - 6 - (x + 8);
        for (LumenConsole row : rows) {
            if (top + ROW_HEIGHT > y + height - 2) {
                break;
            }
            text.draw(graphics, title(row.console()), x + 8, top + 2, nameWidth, 0xFFEAF6FF);
            text.draw(graphics, who(row), x + 8, top + 12, nameWidth, stateColour(row.state()));
            Optional<Component> key = keyLabel(row);
            if (key.isPresent()) {
                boolean hovered = mouseX >= keyX && mouseX < keyX + KEY_WIDTH && mouseY >= top + 3
                        && mouseY < top + 3 + KEY_HEIGHT;
                HoloChrome.key(graphics, font, keyX, top + 3, KEY_WIDTH, KEY_HEIGHT, key.get(), true, hovered,
                        accent(row));
                Component fitted = ConsoleChrome.fit(font, key.get(), KEY_WIDTH - 4);
                text.record(fitted.getString(), key.get().getString(),
                        keyX + (KEY_WIDTH - font.width(fitted) + 1) / 2, top + 3 + (KEY_HEIGHT - 8) / 2,
                        KEY_WIDTH - 4);
            }
            top += ROW_HEIGHT;
        }
    }

    boolean mouseClicked(double mouseX, double mouseY) {
        int top = y + FIRST_ROW;
        int keyX = x + width - KEY_WIDTH - 6;
        for (LumenConsole row : rows()) {
            if (top + ROW_HEIGHT > y + height - 2) {
                break;
            }
            if (mouseX >= keyX && mouseX < keyX + KEY_WIDTH && mouseY >= top + 3 && mouseY < top + 3 + KEY_HEIGHT
                    && keyLabel(row).isPresent()) {
                press(row);
                return true;
            }
            top += ROW_HEIGHT;
        }
        return false;
    }

    private void press(LumenConsole row) {
        String tool = row.state().equals("COMPUTER") ? "computer_release_control" : "computer_take_control";
        String arguments = "{\"console\":\"" + row.console() + "\"}";
        LumenClient.get().touch();
        LumenClient.get().controller().ifPresent(lumen -> lumen.log().add(ChatLog.Kind.TOOL, tool + " " + arguments));
        LumenClient.get().gateway().call(tool, arguments).whenComplete((outcome, failure) -> {
            LumenClient.get().controller().ifPresent(lumen -> {
                if (failure != null || outcome == null) {
                    lumen.log().add(ChatLog.Kind.ERROR, tool + ": the request could not reach the ship.");
                    return;
                }
                List<String> lines = ResultText.lines(outcome.status(), outcome.body());
                lumen.log().add(ChatLog.Kind.RESULT, tool + ": " + lines.get(0), lines.subList(1, lines.size()));
            });
            LumenClient.get().wantCatalog();
        });
    }

    private static Optional<Component> keyLabel(LumenConsole row) {
        return switch (row.state()) {
            case "FREE" -> Optional.of(Component.translatable("screen.voidcraft.computer.take"));
            case "AUTOMATION" -> Optional.of(Component.translatable("screen.voidcraft.computer.take_over"));
            case "COMPUTER" -> Optional.of(Component.translatable("screen.voidcraft.computer.release"));
            default -> Optional.empty();
        };
    }

    private static int accent(LumenConsole row) {
        return switch (row.state()) {
            case "AUTOMATION" -> 0xFFB347;
            case "COMPUTER" -> 0x7CE38B;
            default -> HoloChrome.CYAN;
        };
    }

    private static int stateColour(String state) {
        return switch (state) {
            case "COMPUTER" -> 0xFF7CE38B;
            case "CREWED", "CAPTAIN" -> 0xFFB9D5E2;
            case "AUTOMATION" -> 0xFFFFC266;
            case "LOCKED" -> 0xFFFF9F80;
            default -> 0xFF7F8E99;
        };
    }

    /** @return who has the console, in words: "Crewed by Ana", "The computer", "Free" */
    private static String who(LumenConsole row) {
        String key = "screen.voidcraft.computer.state." + row.state().toLowerCase(Locale.ROOT);
        if (row.state().equals("CREWED") && !row.holder().isEmpty()) {
            return Component.translatable("screen.voidcraft.computer.state.crewed_by", row.holder()).getString();
        }
        return Language.getInstance().has(key) ? Component.translatable(key).getString() : words(row.state());
    }

    /**
     * @param console a console's role path, such as {@code damage_control}
     * @return its name, as the player reads it
     */
    static String title(String console) {
        String key = "screen.voidcraft.computer.console." + console;
        return Language.getInstance().has(key) ? Component.translatable(key).getString() : words(console);
    }

    private static String words(String word) {
        String spaced = word.replace('_', ' ').toLowerCase(Locale.ROOT);
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }
}
