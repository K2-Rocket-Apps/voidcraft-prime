package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenController;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.agent.Persona;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;

/**
 * Lumen's settings, kept on the player's machine (ADR-0136 D10 to D12): where answers come from (the typed console
 * alone, a local model, or a cloud provider the player consented to), the API key, the local runtime and its download,
 * the voice and the wake word (Issue #522), and how Lumen speaks. Nothing here is sent to a server.
 *
 * <p><b>Consent.</b> A cloud provider is used only after the player has read what is sent and agreed, per provider. The
 * text says what leaves the machine (the conversation, and tool answers describing what the player's own station can
 * see) and what never does (no account or server identity, no audio, the key only to that provider).
 *
 * <p><b>Downloads.</b> Nothing is downloaded until the player has seen every file, its source and its size, and pressed
 * approve; the download fetches exactly that plan and verifies every file.
 */
public final class LumenSettingsScreen extends Screen {

    private enum Tab { GENERAL, CLOUD, LOCAL, VOICE }

    private static final String CONSENT_TEXT = "Using a cloud model sends your conversation with Lumen to %s: what you"
            + " say or type, Lumen's answers, the list of ship computer tools, and each tool's answer, which describes"
            + " what your own station can see of your ship and its surroundings. It does not send your Minecraft"
            + " account, the server's address, or any audio (only the transcript of what you said). Your API key goes"
            + " only to %s. The provider keeps and uses this data under its own terms. You can withdraw consent here"
            + " at any time; the typed console and a local model need no consent.";

    private static Tab lastTab = Tab.GENERAL;

    private final @Nullable Screen parent;
    private Tab tab = lastTab;
    private LumenSettings settings;
    private EditBox keyBox;
    private EditBox modelBox;
    private EditBox urlBox;
    private EditBox nameBox;
    private EditBox addressBox;
    private EditBox notesBox;
    private String message = "";

    /**
     * The credential store, off the game's thread: a keyring's unlock prompt or a PowerShell start can take seconds,
     * and a frozen frame for that long is a frozen game.
     */
    private static final ExecutorService KEY_WORK = Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "voidcraft-lumen-keys");
        thread.setDaemon(true);
        return thread;
    });

    /** Whether each account has a key stored, as last read; absent while it is being read. */
    private final Map<String, Boolean> keyStored = new HashMap<>();
    private List<LumenServices.LocalRuntime.PlannedFile> plan = List.of();
    private String planFor = "";
    private CancelToken download;
    private double downloadFraction;
    private String downloadLine = "";
    private final List<String> body = new ArrayList<>();
    /** Whether the wake word's files are installed, as of the last time the widgets were built. */
    private boolean wakeReady;

    /**
     * @param parent where to come back to
     */
    public LumenSettingsScreen(@Nullable Screen parent) {
        super(Component.translatable("screen.voidcraft.lumen_settings.title"));
        this.parent = parent;
        this.settings = LumenClient.get().controller().map(LumenController::settings).orElse(LumenSettings.DEFAULTS);
    }

    @Override
    protected void init() {
        body.clear();
        int left = width / 2 - 160;
        int top = 34;
        int tabWidth = 76;
        for (Tab each : Tab.values()) {
            int index = each.ordinal();
            HoloButton key = HoloButton.holo(Component.translatable("screen.voidcraft.lumen_settings.tab."
                    + each.name().toLowerCase(Locale.ROOT)), button -> {
                        keepText();
                        tab = each;
                        lastTab = each;
                        rebuildWidgets();
                    }).bounds(left + index * (tabWidth + 4), top, tabWidth, 18).build();
            key.selected(each == tab);
            addRenderableWidget(key);
        }
        int y = top + 28;
        switch (tab) {
            case GENERAL -> general(left, y);
            case CLOUD -> cloud(left, y);
            case LOCAL -> local(left, y);
            case VOICE -> voice(left, y);
            default -> { }
        }
        addRenderableWidget(HoloButton.holo(Component.translatable("gui.done"), button -> onClose())
                .bounds(width / 2 - 50, height - 28, 100, 20).build());
    }

    private void general(int left, int y) {
        addRenderableWidget(CycleButton.<LumenSettings.Mode>builder(mode -> Component.translatable(
                "screen.voidcraft.lumen_settings.mode." + mode.name().toLowerCase(Locale.ROOT)))
                .withValues(LumenSettings.Mode.values()).withInitialValue(settings.mode())
                .create(left, y, 320, 20, Component.translatable("screen.voidcraft.lumen_settings.mode"),
                        (button, mode) -> apply(settings.withMode(mode))));
        nameBox = box(left, y + 26, 150, Persona.MAX_NAME_CHARS, settings.persona().name(),
                "screen.voidcraft.lumen_settings.name");
        addressBox = box(left + 170, y + 26, 150, Persona.MAX_NAME_CHARS, settings.persona().address(),
                "screen.voidcraft.lumen_settings.address");
        addRenderableWidget(CycleButton.<Persona.Tone>builder(tone -> Component.translatable(
                "screen.voidcraft.lumen_settings.tone." + tone.id()))
                .withValues(Persona.Tone.values()).withInitialValue(settings.persona().tone())
                .create(left, y + 52, 320, 20, Component.translatable("screen.voidcraft.lumen_settings.tone"),
                        (button, tone) -> {
                            keepText();
                            Persona p = settings.persona();
                            apply(settings.withPersona(new Persona(p.name(), tone, p.address(), p.notes())));
                        }));
        notesBox = box(left, y + 78, 320, Persona.MAX_NOTES_CHARS, settings.persona().notes(),
                "screen.voidcraft.lumen_settings.notes");
        addRenderableWidget(CycleButton.onOffBuilder(settings.proactiveAlerts())
                .create(left, y + 104, 156, 20, Component.translatable("screen.voidcraft.lumen_settings.alerts"),
                        (button, on) -> apply(settings.withProactiveAlerts(on))));
        addRenderableWidget(CycleButton.onOffBuilder(settings.keepHistory())
                .create(left + 164, y + 104, 156, 20, Component.translatable("screen.voidcraft.lumen_settings.history"),
                        (button, on) -> apply(settings.withKeepHistory(on))));
        body.add("Typed console: no model; type a tool's name, or help. Local: a model on this machine, outside the"
                + " game. Cloud: a provider you consent to below.");
    }

    private void cloud(int left, int y) {
        LumenSettings.CloudProvider provider = settings.cloud().provider();
        addRenderableWidget(CycleButton.<LumenSettings.CloudProvider>builder(each -> Component.literal(
                each.name().charAt(0) + each.name().substring(1).toLowerCase(Locale.ROOT)))
                .withValues(LumenSettings.CloudProvider.values()).withInitialValue(provider)
                .create(left, y, 156, 20, Component.translatable("screen.voidcraft.lumen_settings.provider"),
                        (button, each) -> {
                            keepText();
                            apply(settings.withCloud(new LumenSettings.Cloud(each, each.defaultModel())));
                            rebuildWidgets();
                        }));
        modelBox = box(left + 164, y, 156, LumenSettings.MAX_TEXT_CHARS, settings.cloud().model(),
                "screen.voidcraft.lumen_settings.model");
        int next = y + 26;
        if (provider == LumenSettings.CloudProvider.CUSTOM) {
            urlBox = box(left, next, 320, LumenSettings.MAX_TEXT_CHARS, settings.customUrl(),
                    "screen.voidcraft.lumen_settings.url");
            next += 26;
        }
        Optional<LumenServices.KeyVault> vault = LumenClient.get().keys();
        String account = provider.name().toLowerCase(Locale.ROOT);
        keyBox = box(left, next, 220, 512, "", "screen.voidcraft.lumen_settings.key");
        keyBox.setFormatter((text, cursor) -> FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen_settings.save_key"),
                button -> {
                    String secret = keyBox.getValue().strip();
                    keyBox.setValue("");
                    if (secret.isEmpty() || vault.isEmpty()) {
                        return;
                    }
                    LumenServices.KeyVault keys = vault.get();
                    keyWork(account, () -> keys.write(account, secret)
                            ? "Key stored in " + keys.describe() + "." : "The key could not be stored.");
                }).bounds(left + 226, next, 46, 20).build());
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen_settings.forget_key"),
                button -> vault.ifPresent(keys -> keyWork(account, () -> keys.delete(account) ? "Key removed."
                        : "No key stored.")))
                .accent(0xFF8A65).bounds(left + 276, next, 44, 20).build());
        next += 26;
        boolean consented = settings.consentedTo(provider);
        addRenderableWidget(HoloButton.holo(Component.translatable(consented
                ? "screen.voidcraft.lumen_settings.withdraw" : "screen.voidcraft.lumen_settings.consent"),
                button -> {
                    keepText();
                    apply(settings.withConsent(provider, !consented));
                    rebuildWidgets();
                }).accent(consented ? 0xFF8A65 : 0x7CE38B).bounds(left, next, 320, 20).build());
        String name = provider == LumenSettings.CloudProvider.CUSTOM ? "your endpoint"
                : provider.name().charAt(0) + provider.name().substring(1).toLowerCase(Locale.ROOT);
        Boolean stored = keyStored.get(account);
        if (stored == null && vault.isPresent() && !keyStored.containsKey(account)) {
            keyWork(account, () -> null);
        }
        body.add((stored == null ? (vault.isPresent() ? "Looking for a stored key" : "No key is stored")
                : stored ? "A key is stored" : "No key is stored")
                + (vault.map(v -> " (" + v.describe() + ").").orElse(".")));
        body.add(consented ? "You have agreed to send conversations to " + name + "." : "Not yet agreed.");
        body.add(String.format(Locale.ROOT, CONSENT_TEXT, name, name));
    }

    /**
     * Runs a credential-store task off the game's thread, then reads whether a key is stored and redraws.
     *
     * @param account the key's account
     * @param task what to do, answering the line to show, or null to show nothing
     */
    private void keyWork(String account, Supplier<String> task) {
        Optional<LumenServices.KeyVault> vault = LumenClient.get().keys();
        if (vault.isEmpty()) {
            return;
        }
        keyStored.put(account, null);
        CompletableFuture.supplyAsync(() -> {
            String said;
            try {
                said = task.get();
            } catch (RuntimeException refused) {
                // A key the store cannot hold, such as one with a character outside printable ASCII. The message
                // never quotes the key.
                said = "The key could not be stored: " + refused.getClass().getSimpleName() + ".";
            }
            boolean has;
            try {
                has = vault.get().has(account);
            } catch (RuntimeException unreadable) {
                has = false;
            }
            return new KeyAnswer(said, has);
        }, KEY_WORK).thenAccept(done -> Minecraft.getInstance().execute(() -> {
            if (done.said() != null) {
                message = done.said();
            }
            keyStored.put(account, done.stored());
            if (Minecraft.getInstance().screen == this) {
                keepText();
                rebuildWidgets();
            }
        }));
    }

    private void local(int left, int y) {
        Optional<LumenServices.LocalRuntime> runtime = LumenClient.get().local();
        if (runtime.isEmpty()) {
            body.add("The local runtime is not available in this client.");
            return;
        }
        List<LumenServices.LocalRuntime.Model> models = runtime.get().models();
        if (models.isEmpty()) {
            body.add("No local model is offered for this machine.");
            return;
        }
        LumenServices.LocalRuntime.Model chosen = models.stream()
                .filter(model -> model.id().equals(settings.local().model())).findFirst().orElse(models.get(0));
        addRenderableWidget(CycleButton.<LumenServices.LocalRuntime.Model>builder(model -> Component.literal(
                model.name() + (model.recommended() ? " *" : "")))
                .withValues(models).withInitialValue(chosen)
                .create(left, y, 320, 20, Component.translatable("screen.voidcraft.lumen_settings.local_model"),
                        (button, model) -> {
                            apply(settings.withLocal(new LumenSettings.Local(model.id(), settings.local().thinking(),
                                    settings.local().threads())));
                            plan = List.of();
                            rebuildWidgets();
                        }));
        addRenderableWidget(CycleButton.onOffBuilder(settings.local().thinking())
                .create(left, y + 26, 156, 20, Component.translatable("screen.voidcraft.lumen_settings.thinking"),
                        (button, on) -> apply(settings.withLocal(new LumenSettings.Local(settings.local().model(),
                                on, settings.local().threads())))));
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen_settings.benchmark"),
                button -> runtime.get().benchmark().whenComplete((line, failure) -> Minecraft.getInstance().execute(
                        () -> message = failure != null ? "Benchmark failed: start the model first." : line)))
                .bounds(left + 164, y + 26, 156, 20).build());
        int row = y + 52;
        if (chosen.downloadBytes() > 0) {
            if (!planFor.equals(chosen.id()) || plan.isEmpty()) {
                plan = runtime.get().plan(chosen.id());
                planFor = chosen.id();
            }
            long total = plan.stream().mapToLong(LumenServices.LocalRuntime.PlannedFile::bytes).sum();
            body.add("To run " + chosen.name() + ", these files will be downloaded (" + megabytes(total) + "), each"
                    + " checked against its published SHA-256:");
            for (LumenServices.LocalRuntime.PlannedFile file : plan) {
                body.add("  " + file.name() + " - " + megabytes(file.bytes()) + " from " + file.host() + " ("
                        + file.licence() + ")");
            }
            addRenderableWidget(HoloButton.holo(Component.translatable(download == null
                    ? "screen.voidcraft.lumen_settings.approve_download"
                    : "screen.voidcraft.lumen_settings.cancel_download"), button -> {
                        if (download != null) {
                            download.cancel();
                            return;
                        }
                        startDownload(runtime.get(), chosen.id());
                    }).accent(download == null ? 0x7CE38B : 0xFF8A65).bounds(left, row, 320, 20).build());
        } else {
            addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen_settings.start"),
                    button -> {
                        message = "Starting the local model...";
                        runtime.get().start(settings.local()).whenComplete((done, failure) ->
                                Minecraft.getInstance().execute(() -> message = failure == null
                                        ? "The local model is running." : "The local model did not start: "
                                                + failure.getClass().getSimpleName()));
                    }).accent(0x7CE38B).bounds(left, row, 156, 20).build());
            addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen_settings.stop"),
                    button -> runtime.get().stop()).accent(0xFF8A65).bounds(left + 164, row, 156, 20).build());
        }
        body.add(0, "This machine: " + runtime.get().hardware());
        body.add(1, "Runtime: " + runtime.get().status() + "   (* = recommended for this machine)");
    }

    /**
     * A speech download, the speech runtime's ({@code speech}) or the wake word's ({@code wake}): shown file by file,
     * fetched only on approval, as a model's is.
     */
    private void downloadPlan(int left, int y, LumenServices.LocalRuntime runtime, String planId, String what) {
        if (!planFor.equals(planId) || plan.isEmpty()) {
            plan = runtime.plan(planId);
            planFor = planId;
        }
        if (plan.isEmpty()) {
            return;
        }
        long total = plan.stream().mapToLong(LumenServices.LocalRuntime.PlannedFile::bytes).sum();
        body.add(what + " needs these files (" + megabytes(total) + "), each checked against its published SHA-256:");
        for (LumenServices.LocalRuntime.PlannedFile file : plan) {
            body.add("  " + file.name() + " - " + megabytes(file.bytes()) + " from " + file.host() + " ("
                    + file.licence() + ")");
        }
        addRenderableWidget(HoloButton.holo(Component.translatable(download == null
                ? "screen.voidcraft.lumen_settings.approve_download"
                : "screen.voidcraft.lumen_settings.cancel_download"), button -> {
                    if (download != null) {
                        download.cancel();
                        return;
                    }
                    startDownload(runtime, planId);
                }).accent(download == null ? 0x7CE38B : 0xFF8A65).bounds(left, y, 320, 20).build());
    }

    private void startDownload(LumenServices.LocalRuntime runtime, String modelId) {
        CancelToken cancel = new CancelToken();
        download = cancel;
        downloadFraction = 0;
        runtime.download(modelId, plan, (fraction, line) -> Minecraft.getInstance().execute(() -> {
            downloadFraction = fraction;
            downloadLine = line;
        }), cancel).whenComplete((done, failure) -> Minecraft.getInstance().execute(() -> {
            download = null;
            message = failure == null ? "Downloaded and verified." : cancel.cancelled() ? "Download cancelled."
                    : "Download failed: " + Optional.ofNullable(failure.getCause()).orElse(failure).getMessage();
            plan = List.of();
            rebuildWidgets();
        }));
        rebuildWidgets();
    }

    private void voice(int left, int y) {
        Optional<LumenServices.Voice> runtime = LumenClient.get().voice();
        LumenSettings.Voice v = settings.voice();
        addRenderableWidget(CycleButton.onOffBuilder(v.speak())
                .create(left, y, 156, 20, Component.translatable("screen.voidcraft.lumen_settings.speak"),
                        (button, on) -> apply(settings.withVoice(settings.voice().withSpeak(on)))));
        addRenderableWidget(CycleButton.onOffBuilder(v.pushToTalk())
                .create(left + 164, y, 156, 20, Component.translatable("screen.voidcraft.lumen_settings.ptt"),
                        (button, on) -> apply(settings.withVoice(settings.voice().withPushToTalk(on)))));
        List<LumenServices.Voice.Choice> voices = runtime.map(LumenServices.Voice::voices).orElse(List.of());
        if (!voices.isEmpty()) {
            LumenServices.Voice.Choice chosen = voices.stream().filter(c -> c.id().equals(v.voiceId())).findFirst()
                    .orElse(voices.get(0));
            addRenderableWidget(CycleButton.<LumenServices.Voice.Choice>builder(choice -> Component.literal(
                    choice.name())).withValues(voices).withInitialValue(chosen)
                    .create(left, y + 26, 220, 20, Component.translatable("screen.voidcraft.lumen_settings.voice"),
                            (button, choice) -> apply(settings.withVoice(settings.voice().withVoiceId(choice.id())))));
            addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.lumen_settings.preview"),
                    button -> runtime.get().preview(settings.voice())).bounds(left + 226, y + 26, 94, 20).build());
        }
        addRenderableWidget(new Slider(left, y + 52, 156, "screen.voidcraft.lumen_settings.speed",
                (v.speed() - 0.5) / 1.5, value -> {
                    double speed = Math.round((0.5 + value * 1.5) * 20) / 20.0;
                    apply(settings.withVoice(settings.voice().withSpeed(speed)));
                    return String.format(Locale.ROOT, "%.2fx", speed);
                }));
        addRenderableWidget(new Slider(left + 164, y + 52, 156, "screen.voidcraft.lumen_settings.volume", v.volume(),
                value -> {
                    double volume = Math.round(value * 100) / 100.0;
                    apply(settings.withVoice(settings.voice().withVolume(volume)));
                    return Math.round(volume * 100) + "%";
                }));
        addRenderableWidget(CycleButton.onOffBuilder(v.subtitles())
                .create(left, y + 78, 156, 20, Component.translatable("screen.voidcraft.lumen_settings.subtitles"),
                        (button, on) -> apply(settings.withVoice(settings.voice().withSubtitles(on)))));
        // Issue #522: the wake word. Turning it off closes the microphone on the next client tick.
        addRenderableWidget(CycleButton.onOffBuilder(v.wakeWord())
                .create(left + 164, y + 78, 156, 20,
                        Component.translatable("screen.voidcraft.lumen_settings.wake_word"), (button, on) -> {
                            apply(settings.withVoice(settings.voice().withWakeWord(on)));
                            plan = List.of();
                            rebuildWidgets();
                        }));
        Optional<String> voiceMissing = runtime.flatMap(LumenServices.Voice::unavailable);
        body.add(voiceMissing.map(reason -> "Voice is not ready: " + reason)
                .orElse("Voice runs on this machine, outside the game: speech is transcribed locally and only the"
                        + " words go to your model. Hold B (rebindable) to talk."));
        Optional<String> wakeMissing = runtime.isEmpty() ? Optional.of("voice is not available in this client.")
                : runtime.get().wakeUnavailable();
        wakeReady = wakeMissing.isEmpty();
        if (v.wakeWord() && wakeMissing.isPresent()) {
            body.add("Wake word is not ready: " + wakeMissing.get());
        }
        body.add("With the wake word on, say \"Lumen\" aboard your ship, alone or before an order (\"Lumen, raise"
                + " shields\"). The microphone stays open only while you are aboard a ship whose computer works, and"
                + " is heard only on this machine: a small keyword model listens for the name, and nothing is sent"
                + " anywhere. It never listens while Lumen is speaking. Push-to-talk still works.");
        Optional<LumenServices.LocalRuntime> local = LumenClient.get().local();
        // The wake word's plan holds only what hearing needs; spoken replies' own download follows it if wanted.
        if (local.isPresent() && v.wakeWord() && wakeMissing.isPresent()) {
            downloadPlan(left, y + 104, local.get(), "wake", "The wake word");
        } else if (local.isPresent() && voiceMissing.isPresent()) {
            downloadPlan(left, y + 104, local.get(), "speech", "Speech");
        }
    }

    private EditBox box(int x, int y, int boxWidth, int max, String value, String hint) {
        EditBox box = new EditBox(font, x, y, boxWidth, 20, Component.translatable(hint));
        box.setMaxLength(max);
        box.setValue(value);
        box.setHint(Component.translatable(hint));
        addRenderableWidget(box);
        return box;
    }

    /** Folds the text boxes into the settings, so a tab switch or Done keeps what was typed. */
    private void keepText() {
        if (nameBox != null && addressBox != null && notesBox != null && tab == Tab.GENERAL) {
            Persona p = settings.persona();
            settings = settings.withPersona(new Persona(nameBox.getValue(), p.tone(), addressBox.getValue(),
                    notesBox.getValue()));
        }
        if (modelBox != null && tab == Tab.CLOUD) {
            settings = settings.withCloud(new LumenSettings.Cloud(settings.cloud().provider(), modelBox.getValue()));
            if (urlBox != null) {
                settings = settings.withCustomUrl(urlBox.getValue());
            }
        }
        LumenClient.get().saveSettings(settings);
    }

    private void apply(LumenSettings next) {
        settings = next;
        LumenClient.get().saveSettings(settings);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int left = width / 2 - 170;
        HoloChrome.panel(graphics, left, 8, 340, height - 16, HoloChrome.argb(0xFF, HoloChrome.CYAN));
        HoloChrome.glowText(graphics, font, title, left + 10, 16, HoloChrome.argb(0xFF,
                HoloChrome.hot(HoloChrome.CYAN, 0.3)));
        super.render(graphics, mouseX, mouseY, partialTick);
        int y = textTop();
        for (String paragraph : body) {
            for (FormattedCharSequence line : font.split(Component.literal(paragraph), 320)) {
                if (y > height - 50) {
                    break;
                }
                graphics.drawString(font, line, left + 10, y, 0xFFA9B8C4, false);
                y += 10;
            }
            y += 3;
        }
        if (download != null) {
            HoloChrome.bar(graphics, left + 10, height - 62, 320, 6, (int) (320 * downloadFraction), 0xFF7CE38B);
            graphics.drawString(font, downloadLine, left + 10, height - 54, 0xFFEAF6FF, false);
        } else if (tab == Tab.VOICE && settings.voice().wakeWord()) {
            // Live, unlike the text above: whether the microphone is open for the wake word, and why not.
            LumenClient.get().voice().filter(voice -> wakeReady).ifPresent(voice ->
                    graphics.drawString(font, font.plainSubstrByWidth("Wake word: " + voice.wakeStatus(), 320),
                            left + 10, height - 56, voice.wakeListening() ? 0xFF7CE38B : 0xFFFFC46B, false));
        }
        if (!message.isEmpty()) {
            graphics.drawString(font, message, left + 10, height - 42, 0xFF7FE6FF, false);
        }
    }

    private int textTop() {
        return switch (tab) {
            case GENERAL -> 62 + 130;
            case CLOUD -> 62 + (settings.cloud().provider() == LumenSettings.CloudProvider.CUSTOM ? 104 : 78);
            case LOCAL -> 62 + 78;
            case VOICE -> 62 + 130;
        };
    }

    @Override
    public void onClose() {
        keepText();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String megabytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1_048_576.0);
    }

    /** A slider whose label is the value it sets. */
    /** What a credential-store task said, and whether a key is stored after it. */
    private record KeyAnswer(String said, boolean stored) {
    }

    private static final class Slider extends AbstractSliderButton {

        private final String key;
        private final java.util.function.DoubleFunction<String> onChange;

        Slider(int x, int y, int width, String key, double initial,
                java.util.function.DoubleFunction<String> onChange) {
            super(x, y, width, 20, Component.empty(), Math.max(0, Math.min(1, initial)));
            this.key = key;
            this.onChange = onChange;
            setMessage(Component.translatable(key).append(": ").append(onChange.apply(value)));
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable(key).append(": ").append(onChange.apply(value)));
        }

        @Override
        protected void applyValue() {
            updateMessage();
        }
    }
}
