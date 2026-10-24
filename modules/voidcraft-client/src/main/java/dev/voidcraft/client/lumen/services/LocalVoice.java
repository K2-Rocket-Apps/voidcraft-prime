package dev.voidcraft.client.lumen.services;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.voice.AudioAvailability;
import dev.voidcraft.client.lumen.voice.AudioPlayer;
import dev.voidcraft.client.lumen.voice.MicrophoneCapture;
import dev.voidcraft.client.lumen.voice.Pcm;
import dev.voidcraft.client.lumen.voice.SherpaKokoroSynthesizer;
import dev.voidcraft.client.lumen.voice.SherpaMoonshineRecognizer;
import dev.voidcraft.client.lumen.voice.Speaker;
import dev.voidcraft.client.lumen.voice.VoiceCatalog;
import dev.voidcraft.client.lumen.voice.VoiceSettings;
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
 */
public final class LocalVoice implements LumenServices.Voice {

    /**
     * Where the speech runtime lives.
     *
     * @param recognizer {@code sherpa-onnx-offline}
     * @param synthesizer {@code sherpa-onnx-offline-tts}
     * @param libraries the directory holding onnxruntime's library
     * @param kokoro the Kokoro model directory
     * @param moonshine the Moonshine model directory
     * @param temporary where clips are written while they are worked on
     */
    public record Paths(Path recognizer, Path synthesizer, Path libraries, Path kokoro, Path moonshine,
            Path temporary) {

        public Paths {
            Objects.requireNonNull(recognizer, "recognizer");
            Objects.requireNonNull(synthesizer, "synthesizer");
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
    private Speaker speaker;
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
