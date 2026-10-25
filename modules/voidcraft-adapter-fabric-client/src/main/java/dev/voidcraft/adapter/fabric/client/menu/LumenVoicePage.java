package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.computer.LumenClient;
import dev.voidcraft.adapter.fabric.client.computer.LumenScreens;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.services.LocalRuntimeService;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;

/**
 * Lumen's Voice page (ADR-0136 D11, ADR-0139): the speech runtime and its download; spoken replies, the voice, its speed
 * and volume, a preview and subtitles; push-to-talk, the microphone and the wake word with its own download and live
 * status. Everything here runs on this machine, outside the game, and no audio leaves it.
 */
final class LumenVoicePage implements MenuPage {

    /** How long the preview's result is waited for: Kokoro may take a few seconds to make the first sentence. */
    private static final long PREVIEW_WAIT_MILLIS = 15_000;

    private final VoidcraftMenuScreen screen;
    private long previewAt;
    private boolean previewHeard;
    private String previewText = "";
    private boolean wakeReady;
    /** Whether the speech runtime's files are missing, so its download is listed: read once a build. */
    private boolean speechPlanned;

    LumenVoicePage(VoidcraftMenuScreen screen) {
        this.screen = screen;
    }

    @Override
    public void build(MenuForm form) {
        form.heading(Component.translatable("screen.voidcraft.menu.voice.title"),
                Component.translatable("screen.voidcraft.menu.voice.subtitle"));
        Optional<LumenServices.Voice> runtime = LumenClient.get().voice();
        Optional<LumenServices.LocalRuntime> local = LumenClient.get().local();
        LumenSettings.Voice voice = LumenClient.get().settings().voice();
        Optional<String> missing = runtime.isEmpty()
                ? Optional.of(Component.translatable("screen.voidcraft.menu.voice.no_runtime").getString())
                : runtime.get().unavailable();
        form.card(Component.translatable("screen.voidcraft.menu.voice.card.runtime"), () -> {
            boolean planned = missing.isPresent() && runtime.isPresent() && local.isPresent()
                    && (!local.get().plan(LocalRuntimeService.SPEECH).isEmpty()
                            || LumenDownload.get().running(LocalRuntimeService.SPEECH));
            speechPlanned = planned;
            if (planned) {
                // What is missing is the download listed under it: said plainly, rather than the runtime's own words.
                form.paragraph(Component.translatable("screen.voidcraft.menu.voice.download_needed"), MenuForm.WARN);
                DownloadPlanRows.build(form, screen, local.get(), LocalRuntimeService.SPEECH,
                        Component.translatable("screen.voidcraft.menu.voice.speech"));
            } else {
                form.paragraph(missing.map(reason -> Component.translatable("screen.voidcraft.menu.voice.not_ready",
                        reason)).orElse(Component.translatable("screen.voidcraft.menu.voice.ready")),
                        missing.isPresent() ? MenuForm.WARN : MenuForm.GOOD);
            }
        });
        form.card(Component.translatable("screen.voidcraft.menu.voice.card.replies"), () -> {
            form.row(Component.translatable("screen.voidcraft.lumen_settings.speak"), box -> MenuPage.toggle(box,
                    voice.speak(), on -> save(current().withSpeak(on))));
            form.help(Component.translatable("screen.voidcraft.menu.voice.speak.help"));
            List<LumenServices.Voice.Choice> voices = runtime.map(LumenServices.Voice::voices).orElse(List.of());
            if (!voices.isEmpty()) {
                List<Component> names = new ArrayList<>();
                int chosen = 0;
                for (int index = 0; index < voices.size(); index++) {
                    names.add(Component.literal(voices.get(index).name()));
                    if (voices.get(index).id().equals(voice.voiceId())) {
                        chosen = index;
                    }
                }
                int selected = chosen;
                form.row(Component.translatable("screen.voidcraft.lumen_settings.voice"), box -> MenuPage.choice(box,
                        names, selected, index -> save(current().withVoiceId(voices.get(index).id()))));
            }
            form.row(Component.translatable("screen.voidcraft.lumen_settings.speed"), box -> new HoloSlider(box.x(),
                    box.y(), box.width(), box.height(), (voice.speed() - 0.5) / 1.5, value -> Component.literal(
                            String.format(Locale.ROOT, "%.2fx", speed(value))), value -> save(current()
                                    .withSpeed(speed(value)))));
            form.row(Component.translatable("screen.voidcraft.lumen_settings.volume"), box -> new HoloSlider(box.x(),
                    box.y(), box.width(), box.height(), voice.volume(), value -> Component.literal(
                            Math.round(value * 100) + "%"), value -> save(current().withVolume(
                                    Math.round(value * 100) / 100.0))));
            form.row(Component.translatable("screen.voidcraft.lumen_settings.subtitles"), box -> MenuPage.toggle(box,
                    voice.subtitles(), on -> save(current().withSubtitles(on))));
            form.row(Component.translatable("screen.voidcraft.lumen_settings.preview"), box -> {
                var preview = MenuPage.key(box, Component.translatable("screen.voidcraft.menu.voice.preview"),
                        Component.translatable("screen.voidcraft.menu.voice.preview.hint"), 0x38E1FF,
                        button -> runtime.ifPresent(speech -> {
                            previewAt = Util.getMillis();
                            previewHeard = false;
                            previewText = "";
                            speech.preview(current());
                        }));
                preview.active = runtime.isPresent() && missing.isEmpty();
                return preview;
            });
            form.liveParagraph(2, () -> preview(runtime), this::previewArgb);
            // Issue #526 (voice): the activation chime and acknowledgement switches, and the voice self-test's status,
            // belong in this card and the next, as rows like these, once LumenSettings.Voice and the runtime carry them.
        });
        form.card(Component.translatable("screen.voidcraft.menu.voice.card.listening"), () -> {
            form.row(Component.translatable("screen.voidcraft.lumen_settings.ptt"), box -> MenuPage.toggle(box,
                    voice.pushToTalk(), on -> save(current().withPushToTalk(on))));
            form.help(Component.translatable("screen.voidcraft.menu.voice.ptt.help",
                    ControlsPage.boundTo("key.voidcraft.lumen_talk")));
            form.live(Component.translatable("screen.voidcraft.menu.voice.microphone"), () -> microphone(runtime),
                    () -> LumenScreens.pushToTalkRecording() || runtime.map(LumenServices.Voice::wakeListening)
                            .orElse(false) ? MenuForm.GOOD : MenuForm.NOTE, 3);
            form.row(Component.translatable("screen.voidcraft.lumen_settings.wake_word"), box -> MenuPage.toggle(box,
                    voice.wakeWord(), on -> {
                        save(current().withWakeWord(on));
                        screen.rebuild();
                    }));
            form.help(Component.translatable("screen.voidcraft.menu.voice.wake.help"));
            Optional<String> wakeMissing = runtime.isEmpty()
                    ? Optional.of(Component.translatable("screen.voidcraft.menu.voice.no_runtime").getString())
                    : runtime.get().wakeUnavailable();
            wakeReady = wakeMissing.isEmpty();
            if (voice.wakeWord()) {
                if (wakeMissing.isPresent()) {
                    form.paragraph(Component.translatable("screen.voidcraft.menu.voice.wake.not_ready",
                            wakeMissing.get()), MenuForm.WARN);
                    local.ifPresent(runtimeService -> DownloadPlanRows.build(form, screen, runtimeService,
                            LocalRuntimeService.WAKE, Component.translatable("screen.voidcraft.menu.voice.wake")));
                } else {
                    form.live(Component.translatable("screen.voidcraft.menu.voice.wake.status"),
                            () -> Component.literal(runtime.map(LumenServices.Voice::wakeStatus).orElse("")),
                            () -> runtime.map(LumenServices.Voice::wakeListening).orElse(false) ? MenuForm.GOOD
                                    : MenuForm.WARN);
                }
            }
        });
        form.paragraph(Component.translatable("screen.voidcraft.menu.voice.private"), MenuForm.NOTE);
    }

    private static double speed(double value) {
        return Math.round((0.5 + value * 1.5) * 20) / 20.0;
    }

    private Component preview(Optional<LumenServices.Voice> runtime) {
        if (previewAt == 0 || runtime.isEmpty()) {
            return Component.empty();
        }
        Optional<String> speaking = runtime.get().subtitle();
        if (speaking.isPresent()) {
            previewHeard = true;
            previewText = speaking.get();
        }
        if (previewHeard) {
            return Component.translatable("screen.voidcraft.menu.voice.preview.played", previewText);
        }
        if (Util.getMillis() - previewAt < PREVIEW_WAIT_MILLIS) {
            return Component.translatable("screen.voidcraft.menu.voice.preview.preparing");
        }
        return runtime.get().unavailable().map(reason -> Component.translatable(
                "screen.voidcraft.menu.voice.not_ready", reason))
                .orElse(Component.translatable(current().subtitles() ? "screen.voidcraft.menu.voice.preview.silent"
                        : "screen.voidcraft.menu.voice.preview.unconfirmed"));
    }

    private int previewArgb() {
        if (previewHeard) {
            return MenuForm.GOOD;
        }
        return Util.getMillis() - previewAt < PREVIEW_WAIT_MILLIS ? MenuForm.NOTE : MenuForm.WARN;
    }

    private Component microphone(Optional<LumenServices.Voice> runtime) {
        if (runtime.isEmpty()) {
            return Component.translatable("screen.voidcraft.menu.voice.no_runtime");
        }
        if (LumenScreens.pushToTalkRecording()) {
            return Component.translatable("screen.voidcraft.menu.voice.microphone.recording");
        }
        if (runtime.get().wakeListening()) {
            return Component.translatable("screen.voidcraft.menu.voice.microphone.wake");
        }
        if (speechPlanned) {
            return Component.translatable("screen.voidcraft.menu.voice.microphone.download");
        }
        return runtime.get().unavailable().map(reason -> Component.translatable(
                "screen.voidcraft.menu.voice.microphone.unavailable", reason))
                .orElse(Component.translatable("screen.voidcraft.menu.voice.microphone.closed"));
    }

    @Override
    public void tick() {
        Optional<LumenServices.Voice> runtime = LumenClient.get().voice();
        boolean ready = runtime.isPresent() && runtime.get().wakeUnavailable().isEmpty();
        if (ready != wakeReady && LumenClient.get().settings().voice().wakeWord()) {
            screen.rebuild();
        }
    }

    private static LumenSettings.Voice current() {
        return LumenClient.get().settings().voice();
    }

    private static void save(LumenSettings.Voice next) {
        LumenClient.get().saveSettings(LumenClient.get().settings().withVoice(next));
    }
}
