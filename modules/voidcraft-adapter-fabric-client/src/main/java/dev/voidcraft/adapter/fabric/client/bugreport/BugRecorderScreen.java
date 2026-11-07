package dev.voidcraft.adapter.fabric.client.bugreport;

import dev.voidcraft.client.bugreport.BugRecording;
import dev.voidcraft.client.bugreport.BugReportText;
import dev.voidcraft.client.bugreport.OutcomeChains;
import dev.voidcraft.client.bugreport.RecordedEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * The Bug Recorder's screen (ADR-0159 D1): every control the recorder has, the recorded actions with the server's
 * answer under each, and the latest logs and performance numbers. Plain vanilla widgets: it is a working tool.
 */
public final class BugRecorderScreen extends Screen {

    private static final int BUTTON_WIDTH = 150;
    private static final int ROW = 22;
    private static final int TEXT = 0xFFE0E0E0;
    private static final int DIM = 0xFF9AA4B0;
    private static final int WARN = 0xFFFFB050;

    @Nullable
    private final Screen parent;
    private EditBox expected;
    private EditBox observed;
    private String scope = "NORMAL";
    private boolean logsView;
    private int scroll;
    private int refresh;
    private List<String> lines = List.of();

    /** @param parent the screen to go back to, or null for the game */
    public BugRecorderScreen(@Nullable Screen parent) {
        super(Component.literal("Voidcraft Bug Recorder"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int x = 8;
        int y = 24;
        addRenderableWidget(button("Start Recording", x, y, b -> BugRecorderClient.start(scope)));
        addRenderableWidget(button("Stop Recording", x, y += ROW, b -> BugRecorderClient.stop()));
        addRenderableWidget(button("Mark Bug / Capture Incident", x, y += ROW, b -> {
            BugRecorderClient.mark(expected.getValue(), observed.getValue());
            expected.setValue("");
            observed.setValue("");
        }));
        addRenderableWidget(Button.builder(scopeLabel(), b -> {
            scope = "NORMAL".equals(scope) ? "DETAILED" : "NORMAL";
            b.setMessage(scopeLabel());
        }).bounds(x, y += ROW, BUTTON_WIDTH, 20).build());
        addRenderableWidget(button("Copy Reproduction Steps", x, y += ROW, b -> shown().ifPresentOrElse(recording -> {
            minecraft.keyboardHandler.setClipboard(BugReportText.steps(recording));
            BugRecorderClient.say("Steps copied to the clipboard");
        }, () -> BugRecorderClient.say("Nothing recorded yet"))));
        addRenderableWidget(button("Export Replay", x, y += ROW, b -> export(BugReportExporter.Kind.REPLAY)));
        addRenderableWidget(button("Export Full Bug Report ZIP", x, y += ROW,
                b -> export(BugReportExporter.Kind.FULL)));
        addRenderableWidget(button("Open Reports Folder", x, y += ROW, b -> {
            Path root = BugReportExporter.root();
            try {
                Files.createDirectories(root);
            } catch (IOException failed) {
                BugRecorderClient.say("Cannot create " + root + ": " + failed.getMessage());
            }
            Util.getPlatform().openFile(root.toFile());
        }));
        addRenderableWidget(button("Replay Latest", x, y += ROW, b -> {
            Optional<Path> latest = BugReportExporter.newestRecording();
            if (latest.isEmpty()) {
                BugRecorderClient.say("No exported recording in " + BugReportExporter.root());
                return;
            }
            BugReplayRunner.startFrom(latest.get()).ifPresent(runner -> {
                BugRecorderClient.replay(runner);
                onClose();
            });
        }));
        addRenderableWidget(button("View: Actions / Logs & Perf", x, y += ROW, b -> {
            logsView = !logsView;
            scroll = 0;
        }));
        addRenderableWidget(button("Done", x, y += ROW, b -> onClose()));
        int right = x + BUTTON_WIDTH + 10;
        int fieldWidth = Math.max(80, (width - right - 16) / 2);
        expected = new EditBox(font, right, 24, fieldWidth, 18, Component.literal("Expected"));
        expected.setMaxLength(256);
        expected.setHint(Component.literal("Expected..."));
        observed = new EditBox(font, right + fieldWidth + 6, 24, fieldWidth, 18, Component.literal("Observed"));
        observed.setMaxLength(256);
        observed.setHint(Component.literal("Observed..."));
        addRenderableWidget(expected);
        addRenderableWidget(observed);
        refresh = 0;
    }

    private Component scopeLabel() {
        return Component.literal("Recording Scope: " + ("NORMAL".equals(scope) ? "Normal" : "Detailed"));
    }

    private static Button button(String label, int x, int y, Button.OnPress press) {
        return Button.builder(Component.literal(label), press).bounds(x, y, BUTTON_WIDTH, 20).build();
    }

    private static Optional<BugRecording> shown() {
        return BugRecorderClient.shown();
    }

    private void export(BugReportExporter.Kind kind) {
        Optional<BugRecording> recording = shown();
        if (recording.isEmpty()) {
            BugRecorderClient.say("Nothing recorded yet");
            return;
        }
        BugRecorderClient.say("Writing...");
        BugReportExporter.export(recording.get(), kind, BugRecorderClient::say);
    }

    @Override
    public void tick() {
        if (refresh-- <= 0) {
            refresh = 10;
            lines = logsView ? logLines() : actionLines();
        }
    }

    private static List<String> actionLines() {
        Optional<BugRecording> shown = shown();
        List<String> out = new ArrayList<>();
        if (shown.isEmpty()) {
            out.add("No recording yet. Start Recording, then use the consoles as you did when the bug happened.");
            out.add("End marks an incident from any screen, consoles included.");
            return out;
        }
        BugRecording recording = shown.get();
        for (OutcomeChains.Chain chain : OutcomeChains.of(recording)) {
            out.add(chain.index() + ". " + BugReportText.describe(chain.action(), chain.pressed()));
            for (OutcomeChains.Outcome outcome : chain.outcomes()) {
                out.add("     " + outcome.text());
            }
        }
        for (RecordedEvent event : recording.events()) {
            if (event.kind().equals(RecordedEvent.Kinds.MARK)) {
                out.add(">> incident " + event.field("incident") + " after action " + event.field("after_action")
                        + ": expected \"" + event.field("expected") + "\", observed \"" + event.field("observed")
                        + "\"");
            } else if (event.kind().equals(RecordedEvent.Kinds.SERVER_REFUSED)) {
                out.add("!! server trace refused: " + event.field("reason"));
            }
        }
        return out;
    }

    private static List<String> logLines() {
        List<String> out = new ArrayList<>();
        out.add("Frames (last second): " + BugRecorderClient.framesNow());
        out.add(String.format(java.util.Locale.ROOT, "Recorder self-time: %.2f ms", BugRecorderClient.selfMillis()));
        Optional<BugRecording> shown = shown();
        shown.ifPresent(recording -> {
            List<RecordedEvent> events = recording.events();
            events.stream().filter(event -> event.kind().equals(RecordedEvent.Kinds.SERVER_TICK))
                    .reduce((first, second) -> second)
                    .ifPresent(tick -> out.add("Server tick: mean " + tick.field("mean_ms") + " ms, max "
                            + tick.field("max_ms") + " ms over the last second"));
            out.add("Events: " + events.size() + ", dropped " + recording.dropped());
            out.add("Logged while recording (newest last):");
            int from = Math.max(0, events.size() - 400);
            List<String> logged = new ArrayList<>();
            for (RecordedEvent event : events.subList(from, events.size())) {
                if (event.kind().equals("client.log") || event.kind().equals(RecordedEvent.Kinds.SERVER_LOG)) {
                    logged.add((event.source().equals(RecordedEvent.SERVER) ? "server " : "client ")
                            + event.field("line"));
                }
            }
            out.addAll(logged.subList(Math.max(0, logged.size() - 60), logged.size()));
        });
        return out;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        graphics.drawString(font, title.getString() + (BugRecorderClient.recording() ? "  [RECORDING]" : ""), 8, 8,
                BugRecorderClient.recording() ? WARN : TEXT);
        int right = 8 + BUTTON_WIDTH + 10;
        int top = 48;
        int bottom = height - 8 - 6 * 10;
        int visible = Math.max(1, (bottom - top) / 10);
        int maxWidth = width - right - 8;
        List<String> wrapped = new ArrayList<>();
        for (String line : lines) {
            wrapped.add(font.plainSubstrByWidth(line, maxWidth));
        }
        scroll = Math.max(0, Math.min(scroll, Math.max(0, wrapped.size() - visible)));
        int start = Math.max(0, wrapped.size() - visible - scroll);
        int y = top;
        for (int index = start; index < Math.min(wrapped.size(), start + visible); index++) {
            String line = wrapped.get(index);
            int colour = line.startsWith("     ") ? DIM : line.startsWith(">>") || line.startsWith("!!") ? WARN : TEXT;
            graphics.drawString(font, line, right, y, colour);
            y += 10;
        }
        int statusY = height - 8 - 6 * 10;
        for (String line : BugRecorderClient.status()) {
            graphics.drawString(font, font.plainSubstrByWidth(line, width - 16), 8 + BUTTON_WIDTH + 10, statusY, DIM);
            statusY += 10;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        scroll += delta > 0 ? 3 : -3;
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
