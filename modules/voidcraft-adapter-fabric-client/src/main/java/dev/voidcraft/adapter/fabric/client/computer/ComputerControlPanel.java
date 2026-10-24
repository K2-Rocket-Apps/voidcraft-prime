package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.lumen.ChatLog;
import dev.voidcraft.client.lumen.agent.ToolGateway;
import dev.voidcraft.client.lumen.console.ResultText;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Computer Station's console panel (ADR-0137 D3): each console role, who has its controls, and a key to take or
 * hand back each, with no model involved. It reads and sends exactly what Lumen's {@code computer_control_status},
 * {@code computer_take_control} and {@code computer_release_control} do, through the same server checks.
 *
 * <p>Taking a console automation holds asks twice: the first press arms the key, the second, within a few seconds,
 * stands the automation down. That is the explicit confirmation ADR-0137 D4 asks of the model, asked of the player.
 */
final class ComputerControlPanel {

    /** How often the panel asks who has each console, while open. */
    static final long REFRESH_MILLIS = 2_000;

    /** How long an armed override waits for its second press. */
    static final long ARM_MILLIS = 4_000;

    private static final int ROW_HEIGHT = 22;

    private record Row(String console, String state, String controls) {
    }

    private final Font font;
    private List<Row> rows = List.of();
    private String problem = "";
    private long lastAsked = Long.MIN_VALUE / 2;
    private boolean asking;
    private String armed = "";
    private long armedAt;
    private int x;
    private int y;
    private int width;
    private int height;

    ComputerControlPanel(Font font) {
        this.font = font;
    }

    void layout(int left, int top, int panelWidth, int panelHeight) {
        this.x = left;
        this.y = top;
        this.width = panelWidth;
        this.height = panelHeight;
    }

    void tick() {
        long now = System.currentTimeMillis();
        if (!asking && now - lastAsked >= REFRESH_MILLIS) {
            refresh();
        }
        if (!armed.isEmpty() && now - armedAt > ARM_MILLIS) {
            armed = "";
        }
    }

    private void refresh() {
        asking = true;
        lastAsked = System.currentTimeMillis();
        LumenClient.get().gateway().call("computer_control_status", "{}").whenComplete((outcome, failure) ->
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    asking = false;
                    if (failure != null || outcome == null) {
                        problem = "The ship did not answer.";
                        return;
                    }
                    read(outcome);
                }));
    }

    private void read(ToolGateway.Outcome outcome) {
        if (outcome.status() != LumenToolStatus.OK) {
            List<String> lines = ResultText.lines(outcome.status(), outcome.body());
            problem = lines.size() > 1 ? lines.get(1) : lines.get(0);
            rows = List.of();
            return;
        }
        List<Row> read = new ArrayList<>();
        try {
            JsonValue.Obj body = JsonParser.parseObject(outcome.body(), JsonParser.Limits.DOCUMENT);
            if (body.get("consoles").orElse(JsonValue.NULL) instanceof JsonValue.Arr consoles) {
                for (JsonValue entry : consoles.values()) {
                    if (entry instanceof JsonValue.Obj console) {
                        List<String> controls = new ArrayList<>();
                        if (console.get("controls").orElse(JsonValue.NULL) instanceof JsonValue.Arr names) {
                            names.values().forEach(name -> controls.add(name instanceof JsonValue.Str s ? s.value()
                                    : ""));
                        }
                        read.add(new Row(console.string("console").orElse("?"), console.string("state").orElse("?"),
                                String.join(", ", controls)));
                    }
                }
            }
        } catch (JsonParser.JsonFormatException unreadable) {
            problem = "The ship's answer could not be read.";
            return;
        }
        problem = "";
        rows = List.copyOf(read);
    }

    void render(GuiGraphics graphics, int mouseX, int mouseY) {
        HoloChrome.panel(graphics, x, y, width, height, HoloChrome.argb(0xFF, HoloChrome.CYAN));
        HoloChrome.glowText(graphics, font, Component.translatable("screen.voidcraft.computer.consoles"), x + 8,
                y + 6, HoloChrome.argb(0xFF, HoloChrome.hot(HoloChrome.CYAN, 0.3)));
        if (!problem.isEmpty()) {
            int row = 0;
            for (var line : font.split(Component.literal(problem), width - 16)) {
                graphics.drawString(font, line, x + 8, y + 24 + row++ * 10, 0xFFFFC266, false);
            }
            return;
        }
        int top = y + 22;
        for (Row row : rows) {
            if (top + ROW_HEIGHT > y + height - 4) {
                break;
            }
            graphics.drawString(font, title(row.console()), x + 8, top + 1, 0xFFEAF6FF, false);
            graphics.drawString(font, Component.literal(row.controls()), x + 8, top + 11, 0xFF7F8E99, false);
            Optional<Component> key = keyLabel(row);
            int keyWidth = 64;
            int keyX = x + width - keyWidth - 8;
            if (key.isPresent()) {
                boolean hovered = mouseX >= keyX && mouseX < keyX + keyWidth && mouseY >= top && mouseY < top + 16;
                HoloChrome.key(graphics, font, keyX, top, keyWidth, 16, key.get(), true, hovered, accent(row));
            } else {
                HoloChrome.pill(graphics, font, keyX - 8, top + 3, keyWidth + 8, stateLabel(row), 0x7F8E99);
            }
            top += ROW_HEIGHT;
        }
    }

    boolean mouseClicked(double mouseX, double mouseY) {
        int top = y + 22;
        int keyWidth = 64;
        int keyX = x + width - keyWidth - 8;
        for (Row row : rows) {
            if (top + ROW_HEIGHT > y + height - 4) {
                break;
            }
            if (mouseX >= keyX && mouseX < keyX + keyWidth && mouseY >= top && mouseY < top + 16
                    && keyLabel(row).isPresent()) {
                press(row);
                return true;
            }
            top += ROW_HEIGHT;
        }
        return false;
    }

    private void press(Row row) {
        String tool;
        String arguments;
        switch (row.state()) {
            case "FREE":
                tool = "computer_take_control";
                arguments = "{\"console\":\"" + row.console() + "\"}";
                break;
            case "AUTOMATION":
                if (!armed.equals(row.console())) {
                    armed = row.console();
                    armedAt = System.currentTimeMillis();
                    return;
                }
                armed = "";
                tool = "computer_take_control";
                arguments = "{\"console\":\"" + row.console() + "\",\"override_automation\":true}";
                break;
            case "YOURS":
                tool = "computer_release_control";
                arguments = "{\"console\":\"" + row.console() + "\"}";
                break;
            default:
                return;
        }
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
            lastAsked = Long.MIN_VALUE / 2;
        });
    }

    private Optional<Component> keyLabel(Row row) {
        return switch (row.state()) {
            case "FREE" -> Optional.of(Component.translatable("screen.voidcraft.computer.take"));
            case "AUTOMATION" -> Optional.of(Component.translatable(armed.equals(row.console())
                    ? "screen.voidcraft.computer.confirm" : "screen.voidcraft.computer.override"));
            case "YOURS" -> Optional.of(Component.translatable("screen.voidcraft.computer.release"));
            default -> Optional.empty();
        };
    }

    private static int accent(Row row) {
        return switch (row.state()) {
            case "AUTOMATION" -> 0xFFB347;
            case "YOURS" -> 0x7CE38B;
            default -> HoloChrome.CYAN;
        };
    }

    private static Component stateLabel(Row row) {
        return Component.translatable("screen.voidcraft.computer.state." + row.state().toLowerCase(Locale.ROOT));
    }

    private static Component title(String console) {
        return Component.translatable("screen.voidcraft.computer.console." + console);
    }
}
