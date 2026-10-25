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
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lumen's Voice page (ADR-0136 D11, ADR-0139, Issue #526): the speech runtime, its download and its check; spoken
 * replies, the voice, its speed and volume, subtitles and a preview that reports how it really ended; push-to-talk,
 * the activation chime, the microphone, the wake word with its own download and live status, and the spoken answer to
 * its name. Everything here runs on this machine, outside the game, and no audio leaves it.
 *
 * <p>A check or a preview that failed shows one sentence; everything it said is behind its <i>Details</i> key.
 */
final class LumenVoicePage implements MenuPage {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");

    private final VoidcraftMenuScreen screen;
    private boolean wakeReady;
    /** Whether the speech runtime's files are missing, so its download is listed: read once a build. */
    private boolean speechPlanned;
    /** The speech runtime's check as it was when the page was built; the page is built again when it changes. */
    private LumenServices.Voice.Health builtHealth;
    private boolean healthOpen;
    private volatile boolean previewing;
    private volatile LumenServices.Voice.Spoken previewed;
    private boolean previewOpen;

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
        builtHealth = runtime.map(LumenServices.Voice::health).orElse(null);
        if (builtHealth != null && builtHealth.state() == LumenServices.Voice.Health.State.UNCHECKED) {
            // Checked once a session before its first use: opening this page is a use worth checking for.
            runtime.get().checkHealth(false);
        }
        form.card(Component.translatable("screen.voidcraft.menu.voice.card.runtime"), () -> runtimeRows(form,
                runtime, local, missing));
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
                        button -> runtime.ifPresent(this::preview));
                preview.active = runtime.isPresent() && missing.isEmpty() && !previewing;
                return preview;
            });
            LumenServices.Voice.Spoken result = previewed;
            if (previewing || result != null) {
                form.liveParagraph(2, this::previewLine, this::previewArgb);
            }
            if (result != null && !previewing) {
                form.details(previewOpen, () -> {
                    previewOpen = !previewOpen;
                    screen.rebuild();
                }, result.detailLines());
            }
        });
        form.card(Component.translatable("screen.voidcraft.menu.voice.card.listening"), () -> listeningRows(form,
                runtime, local, voice));
        form.paragraph(Component.translatable("screen.voidcraft.menu.voice.private"), MenuForm.NOTE);
    }

    private void runtimeRows(MenuForm form, Optional<LumenServices.Voice> runtime,
            Optional<LumenServices.LocalRuntime> local, Optional<String> missing) {
        boolean planned = missing.isPresent() && runtime.isPresent() && local.isPresent()
                && (!local.get().plan(LocalRuntimeService.SPEECH).isEmpty()
                        || LumenDownload.get().running(LocalRuntimeService.SPEECH));
        speechPlanned = planned;
        if (planned) {
            // What is missing is the download listed under it: said plainly, rather than the runtime's own words.
            form.paragraph(Component.translatable("screen.voidcraft.menu.voice.download_needed"), MenuForm.WARN);
            DownloadPlanRows.build(form, screen, local.get(), LocalRuntimeService.SPEECH,
                    Component.translatable("screen.voidcraft.menu.voice.speech"), LumenVoicePage::checkAgain);
            return;
        }
        if (runtime.isEmpty()) {
            form.paragraph(Component.translatable("screen.voidcraft.menu.voice.no_runtime"), MenuForm.WARN);
            return;
        }
        LumenServices.Voice speech = runtime.get();
        form.live(Component.translatable("screen.voidcraft.menu.voice.health"),
                () -> Component.literal(speech.health().headline()), () -> healthArgb(speech.health()), 3);
        form.details(healthOpen, () -> {
            healthOpen = !healthOpen;
            screen.rebuild();
        }, builtHealth == null ? List.of() : builtHealth.detailLines());
        form.keys(null, box -> {
            var again = MenuPage.key(box, Component.translatable("screen.voidcraft.menu.voice.health.again"),
                    Component.translatable("screen.voidcraft.menu.voice.health.again.hint"), 0x38E1FF,
                    button -> speech.checkHealth(true));
            again.active = speech.health().state() != LumenServices.Voice.Health.State.CHECKING;
            return again;
        });
    }

    private void listeningRows(MenuForm form, Optional<LumenServices.Voice> runtime,
            Optional<LumenServices.LocalRuntime> local, LumenSettings.Voice voice) {
        form.row(Component.translatable("screen.voidcraft.lumen_settings.ptt"), box -> MenuPage.toggle(box,
                voice.pushToTalk(), on -> save(current().withPushToTalk(on))));
        form.help(Component.translatable("screen.voidcraft.menu.voice.ptt.help",
                ControlsPage.boundTo("key.voidcraft.lumen_talk")));
        form.row(Component.translatable("screen.voidcraft.menu.voice.chime"), box -> MenuPage.toggle(box,
                voice.chime(), on -> save(current().withChime(on))));
        form.help(Component.translatable("screen.voidcraft.menu.voice.chime.help"));
        form.live(Component.translatable("screen.voidcraft.menu.voice.microphone"), () -> microphone(runtime),
                () -> LumenScreens.pushToTalkRecording() || runtime.map(LumenServices.Voice::wakeListening)
                        .orElse(false) ? MenuForm.GOOD : MenuForm.NOTE, 2);
        form.row(Component.translatable("screen.voidcraft.lumen_settings.wake_word"), box -> MenuPage.toggle(box,
                voice.wakeWord(), on -> {
                    save(current().withWakeWord(on));
                    screen.rebuild();
                }));
        form.help(Component.translatable("screen.voidcraft.menu.voice.wake.help"));
        form.row(Component.translatable("screen.voidcraft.menu.voice.acknowledge"), box -> MenuPage.toggle(box,
                voice.acknowledge(), on -> save(current().withAcknowledge(on))));
        form.help(Component.translatable("screen.voidcraft.menu.voice.acknowledge.help"));
        Optional<String> wakeMissing = runtime.isEmpty()
                ? Optional.of(Component.translatable("screen.voidcraft.menu.voice.no_runtime").getString())
                : runtime.get().wakeUnavailable();
        wakeReady = wakeMissing.isEmpty();
        if (!voice.wakeWord()) {
            return;
        }
        if (wakeMissing.isPresent()) {
            form.paragraph(Component.translatable("screen.voidcraft.menu.voice.wake.not_ready", wakeMissing.get()),
                    MenuForm.WARN);
            local.ifPresent(runtimeService -> DownloadPlanRows.build(form, screen, runtimeService,
                    LocalRuntimeService.WAKE, Component.translatable("screen.voidcraft.menu.voice.wake"),
                    LumenVoicePage::checkAgain));
        } else {
            form.live(Component.translatable("screen.voidcraft.menu.voice.wake.status"),
                    () -> Component.literal(runtime.map(LumenServices.Voice::wakeStatus).orElse("")),
                    () -> runtime.map(LumenServices.Voice::wakeListening).orElse(false) ? MenuForm.GOOD
                            : MenuForm.WARN);
        }
    }

    /** A speech or wake-word download has ended: the runtime is checked again, so the page says what it found. */
    private static void checkAgain() {
        LumenClient.get().voice().ifPresent(speech -> speech.checkHealth(true));
    }

    private static int healthArgb(LumenServices.Voice.Health health) {
        return switch (health.state()) {
            case READY -> MenuForm.GOOD;
            case MISSING -> MenuForm.WARN;
            case FAILED -> MenuForm.BAD;
            case UNCHECKED, CHECKING -> MenuForm.NOTE;
        };
    }

    private void preview(LumenServices.Voice speech) {
        previewing = true;
        previewed = null;
        previewOpen = false;
        speech.preview(current()).whenComplete((spoken, failure) -> Minecraft.getInstance().execute(() -> {
            previewing = false;
            if (spoken != null) {
                previewed = spoken;
            } else {
                // The runtime reports every failure it knows of as a FAILED outcome in words, shown as it says it;
                // anything else is a fault for the log, and the player is told only that the sample did not play.
                LOG.warn("the voice sample failed", failure.getCause() != null ? failure.getCause() : failure);
                previewed = new LumenServices.Voice.Spoken(LumenServices.Voice.Spoken.Outcome.FAILED,
                        Component.translatable("screen.voidcraft.menu.voice.preview.failed").getString(), "");
            }
            if (Minecraft.getInstance().screen == screen) {
                screen.rebuild();
            }
        }));
        screen.rebuild();
    }

    private Component previewLine() {
        if (previewing) {
            return Component.translatable("screen.voidcraft.menu.voice.preview.preparing");
        }
        LumenServices.Voice.Spoken result = previewed;
        return result == null ? Component.empty() : Component.literal(result.headline());
    }

    private int previewArgb() {
        LumenServices.Voice.Spoken result = previewed;
        if (previewing || result == null) {
            return MenuForm.NOTE;
        }
        return switch (result.outcome()) {
            case PLAYED -> MenuForm.GOOD;
            case FAILED -> MenuForm.BAD;
            case CANCELLED, DISABLED, NOTHING_TO_SAY -> MenuForm.WARN;
        };
    }

    private static double speed(double value) {
        return Math.round((0.5 + value * 1.5) * 20) / 20.0;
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
        boolean wakeChanged = ready != wakeReady && LumenClient.get().settings().voice().wakeWord();
        boolean healthChanged = runtime.isPresent() && !runtime.get().health().equals(builtHealth);
        if (wakeChanged || healthChanged) {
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
