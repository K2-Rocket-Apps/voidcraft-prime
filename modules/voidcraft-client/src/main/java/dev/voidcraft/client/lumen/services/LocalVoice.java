package dev.voidcraft.client.lumen.services;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.voice.AudioAvailability;
import dev.voidcraft.client.lumen.voice.AudioPlayer;
import dev.voidcraft.client.lumen.voice.MicrophoneCapture;
import dev.voidcraft.client.lumen.voice.Pcm;
import dev.voidcraft.client.lumen.voice.SherpaKeywordSpotter;
import dev.voidcraft.client.lumen.voice.SherpaKokoroSynthesizer;
import dev.voidcraft.client.lumen.voice.SherpaMoonshineRecognizer;
import dev.voidcraft.client.lumen.voice.Speaker;
import dev.voidcraft.client.lumen.voice.VoiceCatalog;
import dev.voidcraft.client.lumen.voice.VoiceSettings;
import dev.voidcraft.client.lumen.voice.WakeWordListener;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Push-to-talk and spoken replies on the player's machine (ADR-0136 D11): the microphone through Java Sound, Moonshine
 * and Kokoro through sherpa-onnx's own programs, outside the game, and playback through Java Sound. It needs the speech
 * runtime and its models downloaded (the local runtime's approved download) and a sound device; without either it says
 * which, and nothing else changes.
 *
 * <p><b>The wake word</b> (Issue #522, ADR-0139) is a {@link WakeWordListener} on its own continuous capture, with
 * sherpa-onnx's keyword spotter and the same Moonshine recognizer push-to-talk uses. It needs the keyword-spotting
 * model too, which has a download of its own, and it never listens while this voice is speaking.
 */
public final class LocalVoice implements LumenServices.Voice {

    /**
     * Where the speech runtime lives.
     *
     * @param recognizer {@code sherpa-onnx-offline}
     * @param synthesizer {@code sherpa-onnx-offline-tts}
     * @param spotter {@code sherpa-onnx-keyword-spotter}
     * @param libraries the directory holding onnxruntime's library
     * @param kokoro the Kokoro model directory
     * @param moonshine the Moonshine model directory
     * @param keywordModel the keyword-spotting model directory
     * @param temporary where clips are written while they are worked on
     */
    public record Paths(Path recognizer, Path synthesizer, Path spotter, Path libraries, Path kokoro, Path moonshine,
            Path keywordModel, Path temporary) {

        public Paths {
            Objects.requireNonNull(recognizer, "recognizer");
            Objects.requireNonNull(synthesizer, "synthesizer");
            Objects.requireNonNull(spotter, "spotter");
            Objects.requireNonNull(keywordModel, "keywordModel");
            Objects.requireNonNull(libraries, "libraries");
            Objects.requireNonNull(kokoro, "kokoro");
            Objects.requireNonNull(moonshine, "moonshine");
            Objects.requireNonNull(temporary, "temporary");
        }
    }

    private final Paths paths;
    private final ProcessRunner runner;
    private final ExecutorService work;
    private final MicrophoneCapture microphone;
    private final AudioPlayer player;
    private volatile Speaker.Subtitle subtitle;
    private volatile long subtitleShownAt;
    private volatile Speaker speaker;
    private volatile WakeEvents wakeEvents;
    private WakeWordListener wake;
    private SherpaMoonshineRecognizer recognizer;
    private CancelToken transcription = new CancelToken();

    /**
     * @param paths where the speech runtime lives
     * @param runner starts sherpa-onnx's programs
     */
    public LocalVoice(Paths paths, ProcessRunner runner) {
        this.paths = Objects.requireNonNull(paths, "paths");
        this.runner = Objects.requireNonNull(runner, "runner");
        this.work = Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "voidcraft-lumen-voice");
            thread.setDaemon(true);
            return thread;
        });
        this.microphone = new MicrophoneCapture(MicrophoneCapture.systemLines(null));
        this.player = new AudioPlayer(AudioPlayer.systemLines(null));
    }

    @Override
    public Optional<String> unavailable() {
        for (Path required : List.of(paths.recognizer(), paths.synthesizer(), paths.kokoro().resolve("model.onnx"),
                paths.moonshine().resolve("tokens.txt"))) {
            if (!Files.exists(required)) {
                return Optional.of("the speech runtime is not downloaded yet; approve its download in Lumen's"
                        + " settings (Local).");
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<String> wakeUnavailable() {
        // What hearing needs: the spotter and its model, and Moonshine for the words after the name. Not Kokoro.
        for (Path required : List.of(paths.recognizer(), paths.moonshine().resolve("tokens.txt"), paths.spotter(),
                paths.keywordModel().resolve("tokens.txt"),
                paths.keywordModel().resolve("encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"))) {
            if (!Files.exists(required)) {
                return Optional.of("the wake word's files are not downloaded yet; approve their download in Lumen's"
                        + " settings (Voice).");
            }
        }
        return Optional.empty();
    }

    @Override
    public void useWakeEvents(WakeEvents events) {
        this.wakeEvents = events;
    }

    @Override
    public void wake(boolean wanted, boolean enabled) {
        WakeWordListener listener;
        synchronized (this) {
            if (wake == null && !wanted) {
                return;
            }
            listener = wakeListener();
        }
        // While it listens the files are known to be there. Otherwise they are looked for each tick it is wanted: five
        // stat calls, cheap enough, and a download that finishes is picked up on the next tick.
        listener.update(wanted && (listener.listening() || wakeUnavailable().isEmpty()), enabled);
    }

    @Override
    public synchronized boolean wakeListening() {
        return wake != null && wake.listening();
    }

    @Override
    public String wakeStatus() {
        WakeWordListener listener;
        synchronized (this) {
            listener = wake;
        }
        return listener == null ? "off" : listener.status();
    }

    @Override
    public List<Choice> voices() {
        List<Choice> choices = new ArrayList<>();
        for (VoiceCatalog.Voice voice : VoiceCatalog.voices()) {
            choices.add(new Choice(voice.id(), voice.displayName()));
        }
        return choices;
    }

    @Override
    public synchronized void startListening() {
        transcription.cancel();
        transcription = new CancelToken();
        AudioAvailability started = microphone.start();
        if (!started.available()) {
            throw new IllegalStateException(started.reason());
        }
    }

    @Override
    public double level() {
        return microphone.level();
    }

    @Override
    public synchronized CompletableFuture<String> stopListening() {
        Pcm clip = microphone.stop();
        return recognizer().transcribe(clip, transcription);
    }

    @Override
    public synchronized void discardListening() {
        transcription.cancel();
        microphone.stop();
    }

    @Override
    public void speak(String text, LumenSettings.Voice settings) {
        speaker().speak(text, convert(settings));
    }

    @Override
    public void stopSpeaking() {
        speaker().cancel();
        subtitle = null;
    }

    @Override
    public void preview(LumenSettings.Voice settings) {
        speaker().preview(convert(settings).withEnabled(true));
    }

    @Override
    public Optional<String> subtitle() {
        Speaker.Subtitle shown = subtitle;
        if (shown == null || System.currentTimeMillis() - subtitleShownAt > shown.durationMillis() + 500) {
            return Optional.empty();
        }
        return Optional.of(shown.text());
    }

    /** Stops everything; the game is closing. */
    public void shutdown() {
        WakeWordListener listener;
        synchronized (this) {
            listener = wake;
        }
        if (listener != null) {
            listener.shutdown();
        }
        transcription.cancel();
        if (speaker != null) {
            speaker.cancel();
        }
        player.close();
        work.shutdownNow();
    }

    private synchronized Speaker speaker() {
        if (speaker == null) {
            SherpaKokoroSynthesizer synthesizer = new SherpaKokoroSynthesizer(SherpaKokoroSynthesizer.Config.of(
                    paths.synthesizer(), paths.libraries(), paths.kokoro(), paths.temporary()), runner, work);
            speaker = new Speaker(synthesizer, player, shown -> {
                subtitle = shown;
                subtitleShownAt = System.currentTimeMillis();
            });
        }
        return speaker;
    }

    private synchronized WakeWordListener wakeListener() {
        if (wake == null) {
            MicrophoneCapture capture = new MicrophoneCapture(MicrophoneCapture.systemLines(null), runnable -> {
                Thread thread = new Thread(runnable, "voidcraft-lumen-wake-microphone");
                thread.setDaemon(true);
                return thread;
            });
            SherpaKeywordSpotter spotter = new SherpaKeywordSpotter(SherpaKeywordSpotter.Config.of(paths.spotter(),
                    paths.libraries(), paths.keywordModel(), paths.temporary()), runner, work);
            wake = new WakeWordListener(new WakeWordListener.Microphone() {
                @Override
                public AudioAvailability start(MicrophoneCapture.FrameSink sink) {
                    return capture.stream(sink);
                }

                @Override
                public boolean capturing() {
                    return capture.capturing();
                }

                @Override
                public void stop() {
                    capture.stop();
                }
            }, spotter, recognizer(), () -> {
                Speaker talking = speaker;
                return talking != null && talking.speaking();
            }, () -> System.nanoTime() / 1_000_000L, relay());
        }
        return wake;
    }

    /** The listener's events, handed to whoever {@link #useWakeEvents} named, or dropped. */
    private WakeWordListener.Events relay() {
        return new WakeWordListener.Events() {
            @Override
            public void listening() {
                WakeEvents to = wakeEvents;
                if (to != null) {
                    to.listening();
                }
            }

            @Override
            public void woke() {
                WakeEvents to = wakeEvents;
                if (to != null) {
                    to.woke();
                }
            }

            @Override
            public void awaiting() {
                WakeEvents to = wakeEvents;
                if (to != null) {
                    to.awaiting();
                }
            }

            @Override
            public void order(String text) {
                WakeEvents to = wakeEvents;
                if (to != null) {
                    to.order(text);
                }
            }

            @Override
            public void notice(String text) {
                WakeEvents to = wakeEvents;
                if (to != null) {
                    to.notice(text);
                }
            }
        };
    }

    private synchronized SherpaMoonshineRecognizer recognizer() {
        if (recognizer == null) {
            recognizer = new SherpaMoonshineRecognizer(SherpaMoonshineRecognizer.Config.of(paths.recognizer(),
                    paths.libraries(), paths.moonshine(), paths.temporary()), runner, work);
        }
        return recognizer;
    }

    /** The player's settings as the voice package takes them: an unknown voice falls back to the default. */
    static VoiceSettings convert(LumenSettings.Voice settings) {
        String voice = VoiceCatalog.byId(settings.voiceId()).map(VoiceCatalog.Voice::id)
                .orElse(VoiceCatalog.DEFAULT_VOICE_ID);
        return new VoiceSettings(settings.speak(), voice, settings.speed(), settings.volume(), settings.subtitles());
    }
}
