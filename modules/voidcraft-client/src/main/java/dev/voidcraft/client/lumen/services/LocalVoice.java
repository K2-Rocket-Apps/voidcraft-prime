package dev.voidcraft.client.lumen.services;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.voice.AudioAvailability;
import dev.voidcraft.client.lumen.voice.AudioPlayer;
import dev.voidcraft.client.lumen.voice.Chime;
import dev.voidcraft.client.lumen.voice.DevAudio;
import dev.voidcraft.client.lumen.voice.MicrophoneCapture;
import dev.voidcraft.client.lumen.voice.Pcm;
import dev.voidcraft.client.lumen.voice.SherpaKeywordSpotter;
import dev.voidcraft.client.lumen.voice.SherpaKokoroSynthesizer;
import dev.voidcraft.client.lumen.voice.SherpaMoonshineRecognizer;
import dev.voidcraft.client.lumen.voice.SherpaRuntimeCheck;
import dev.voidcraft.client.lumen.voice.Speaker;
import dev.voidcraft.client.lumen.voice.UtteranceDetector;
import dev.voidcraft.client.lumen.voice.VoiceCatalog;
import dev.voidcraft.client.lumen.voice.VoiceProblem;
import dev.voidcraft.client.lumen.voice.VoiceSettings;
import dev.voidcraft.client.lumen.voice.WakeWordListener;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Push-to-talk and spoken replies on the player's machine (ADR-0136 D11): the microphone through Java Sound, Moonshine
 * and Kokoro through sherpa-onnx's own programs, outside the game, and playback through Java Sound. It needs the speech
 * runtime and its models downloaded (the local runtime's approved download) and a sound device; without either it says
 * which, and nothing else changes.
 *
 * <p><b>The wake word</b> (Issue #522, ADR-0139) is a {@link WakeWordListener} on its own continuous capture, with
 * sherpa-onnx's keyword spotter and the same Moonshine recognizer push-to-talk uses. It needs the keyword-spotting
 * model too, which has a download of its own, and it never listens while this voice is speaking.
 *
 * <p><b>Checked before first use</b> (Issue #526). Downloading a model is not the same as the pipeline working: on
 * Windows every program crashed on an incompatible {@code onnxruntime.dll} while the setup said voice was installed.
 * So once a session, before the first program runs, and off the game's thread: the runtime is
 * {@linkplain Paths#preparation() prepared} (on Windows its libraries are put beside its programs, which also repairs
 * an earlier install in place), {@code sherpa-onnx-version} is run and the ONNX Runtime it loaded checked
 * ({@link SherpaRuntimeCheck}), and, with Kokoro installed, one short line is really synthesized. Until that passes,
 * the wake word does not open the microphone, and push-to-talk and speech wait for it; when it fails, every use fails
 * with its cause, and {@link #health()} says why.
 *
 * <p><b>The chime and the acknowledgement</b> (Issue #526). When the spotter hears the wake word, the {@link Chime}
 * plays at once; when "Lumen" was said alone, a short spoken "Yes?" (with the persona's form of address) follows it,
 * synthesized ahead of time and kept for the voice, speed and address in use, so it plays without a synthesis'
 * delay. Both are <i>cues</i> the wake word does not listen to ({@link WakeWordListener}). Push-to-talk plays the chime
 * too, as the microphone opens. Each has a setting, on by default.
 *
 * <p><b>Failures</b> come out as one {@link VoiceProblem} each: a short headline for the conversation, the whole
 * technical detail beside it and in the log, and each reported once until that stage works again.
 */
public final class LocalVoice implements LumenServices.Voice {

    /**
     * After a cue stops playing, how long the wake word still does not listen: the room's echo of it and the output
     * device's own latency.
     */
    static final long CUE_TAIL_MILLIS = 250;

    /** The quietest peak the check's test line may have and still count as speech: about -36 dBFS. */
    static final int SPOKEN_PEAK = 500;

    /** How long the voice settings must stand still before the acknowledgement is made for them ahead of time. */
    static final long ACKNOWLEDGEMENT_SETTLE_MILLIS = 1_000;

    /** The least time between two checks a runtime found missing starts by itself, as files arrive. */
    static final long MISSING_RECHECK_MILLIS = 10_000;

    /**
     * The shortest push-to-talk recording judged for digital silence ({@link VoiceProblem#silentMicrophone}): a key
     * held a second and a half is held to speak. A tap, or a press let go of without a word, is shorter, and is simply
     * "heard nothing", so a player who changed their mind is not told their microphone is broken.
     */
    static final long SILENT_CLIP_MILLIS = 1_500;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen/voice");

    /** Makes the speech runtime ready to run before its first program (on Windows, its libraries beside it). */
    @FunctionalInterface
    public interface Preparation {

        /**
         * @return a sentence for the log: what was found, or what was repaired
         * @throws IOException when the runtime is damaged beyond a repair in place, or is not downloaded
         */
        String prepare() throws IOException;

        /**
         * @return the lock a download holds while it unpacks the runtime (Issue #526), held by the check from its
         *     preparation to the end of its version run so it never runs a program half unpacked; by default one
         *     nobody else holds
         */
        default Lock lock() {
            return new ReentrantLock();
        }
    }

    /**
     * Where the speech runtime lives.
     *
     * @param recognizer {@code sherpa-onnx-offline}
     * @param synthesizer {@code sherpa-onnx-offline-tts}
     * @param spotter {@code sherpa-onnx-keyword-spotter}
     * @param version {@code sherpa-onnx-version}
     * @param libraries the directory holding onnxruntime's library
     * @param kokoro the Kokoro model directory
     * @param moonshine the Moonshine model directory
     * @param keywordModel the keyword-spotting model directory
     * @param temporary where clips are written while they are worked on
     * @param preparation what makes the runtime ready to run, before the check runs its first program
     */
    public record Paths(Path recognizer, Path synthesizer, Path spotter, Path version, Path libraries, Path kokoro,
            Path moonshine, Path keywordModel, Path temporary, Preparation preparation) {

        public Paths {
            Objects.requireNonNull(recognizer, "recognizer");
            Objects.requireNonNull(synthesizer, "synthesizer");
            Objects.requireNonNull(spotter, "spotter");
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(keywordModel, "keywordModel");
            Objects.requireNonNull(libraries, "libraries");
            Objects.requireNonNull(kokoro, "kokoro");
            Objects.requireNonNull(moonshine, "moonshine");
            Objects.requireNonNull(temporary, "temporary");
            Objects.requireNonNull(preparation, "preparation");
        }
    }

    private final Paths paths;
    private final ProcessRunner runner;
    private final ExecutorService work;
    private final MicrophoneCapture.LineFactory microphones;
    private final MicrophoneCapture microphone;
    private final AudioPlayer player;
    private final LongSupplier clock;
    private volatile Speaker.Subtitle subtitle;
    private volatile long subtitleShownAt;
    private volatile Speaker speaker;
    private volatile WakeEvents wakeEvents;
    private volatile LumenSettings.Voice voiceSeen = LumenSettings.Voice.DEFAULTS;
    private volatile String address = "";
    private WakeWordListener wake;
    private boolean wakeEnabled;
    private volatile boolean wakeWanted;
    private SherpaMoonshineRecognizer recognizer;
    private SherpaKokoroSynthesizer synthesizer;
    private CancelToken transcription = new CancelToken();

    private final Object checkLock = new Object();
    private volatile Health health = Health.UNCHECKED;
    private volatile Throwable healthCause;
    private CompletableFuture<Health> checking;
    /** The check asked for again while {@link #checking} runs, to start when it ends; null when none is. */
    private CompletableFuture<Health> recheck;
    private long lastMissingCheck = Long.MIN_VALUE / 2;

    private final AtomicInteger chimesPlaying = new AtomicInteger();
    private final AtomicInteger spokenCuesPlaying = new AtomicInteger();
    private volatile long chimeQuietUntil = Long.MIN_VALUE;
    private volatile long spokenQuietUntil = Long.MIN_VALUE;
    /** The acknowledgement's synthesis in flight, stopped when settings it was made for have changed again. */
    private CancelToken acknowledgementCancel = new CancelToken();
    /** When the acknowledgement is next made ahead of time, once the settings have stood still; or never. */
    private volatile long warmAt = Long.MAX_VALUE;
    private String acknowledgementKey = "";
    private CompletableFuture<Pcm> acknowledgement;

    private final Map<String, VoiceProblem.Stage> reported = new ConcurrentHashMap<>();
    private final AtomicLong speech = new AtomicLong();

    /**
     * The voice on this machine's own microphone and speakers, unless a developer seam ({@link DevAudio}) says
     * otherwise.
     *
     * @param paths where the speech runtime lives
     * @param runner starts sherpa-onnx's programs
     */
    public LocalVoice(Paths paths, ProcessRunner runner) {
        this(paths, runner, DevAudio.microphoneLines(), AudioPlayer.systemLines(null),
                () -> System.nanoTime() / 1_000_000L);
        DevAudio.speakerTee().ifPresent(player::tap);
    }

    /**
     * @param paths where the speech runtime lives
     * @param runner starts sherpa-onnx's programs
     * @param microphones where push-to-talk and the wake word record from
     * @param speakers where everything is played
     * @param clock milliseconds, monotonic
     */
    LocalVoice(Paths paths, ProcessRunner runner, MicrophoneCapture.LineFactory microphones,
            AudioPlayer.LineFactory speakers, LongSupplier clock) {
        this.paths = Objects.requireNonNull(paths, "paths");
        this.runner = Objects.requireNonNull(runner, "runner");
        this.microphones = Objects.requireNonNull(microphones, "microphones");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.work = Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "voidcraft-lumen-voice");
            thread.setDaemon(true);
            return thread;
        });
        this.microphone = new MicrophoneCapture(microphones);
        this.player = new AudioPlayer(speakers);
    }

    /** @return the player everything is played on, for a developer's tap */
    AudioPlayer player() {
        return player;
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

    // --------------------------------------------------------------------------------------------------------------
    // The check before first use
    // --------------------------------------------------------------------------------------------------------------

    @Override
    public Health health() {
        return health;
    }

    /**
     * {@inheritDoc}
     *
     * <p>A check asked for again while one is running is not answered by the running one, which may have started
     * before what the caller is asking about (a download that has just finished): one more check is queued to start
     * when the running one ends, and every such request until then shares it.
     */
    @Override
    public CompletableFuture<Health> checkHealth(boolean again) {
        synchronized (checkLock) {
            if (recheck != null) {
                return again ? recheck : checking;
            }
            if (checking != null && !checking.isDone()) {
                if (!again) {
                    return checking;
                }
                // Set before the running check can end, so its ending, even at once on this thread, clears it.
                CompletableFuture<Health> queued = new CompletableFuture<>();
                recheck = queued;
                checking.whenComplete((done, error) -> {
                    CompletableFuture<Health> started;
                    synchronized (checkLock) {
                        recheck = null;
                        started = startCheck();
                    }
                    started.whenComplete((result, failure) -> {
                        if (failure != null) {
                            queued.completeExceptionally(failure);
                        } else {
                            queued.complete(result);
                        }
                    });
                });
                return queued;
            }
            Health now = health;
            long at = clock.getAsLong();
            boolean due = again || now.state() == Health.State.UNCHECKED
                    || (now.state() == Health.State.MISSING && at - lastMissingCheck >= MISSING_RECHECK_MILLIS);
            if (!due) {
                return CompletableFuture.completedFuture(now);
            }
            return startCheck();
        }
    }

    /** Starts a check; the caller holds {@link #checkLock}. */
    private CompletableFuture<Health> startCheck() {
        Health now = health;
        lastMissingCheck = clock.getAsLong();
        health = new Health(Health.State.CHECKING, "Checking the speech runtime...", "", now.sherpaOnnx(),
                now.onnxRuntime());
        CompletableFuture<Health> started = runCheck().handle((result, error) -> {
            Health done = result != null ? result : failed(error, "", "");
            synchronized (checkLock) {
                health = done;
            }
            if (done.ready()) {
                healthCause = null;
                reported.clear();
                LOG.info("speech runtime ready: {}", String.join("; ", done.detailLines()));
                warmAcknowledgement();
            } else {
                LOG.warn("speech runtime {}: {}\n{}", done.state().name().toLowerCase(Locale.ROOT),
                        done.headline(), done.detail());
            }
            return done;
        });
        checking = started;
        return started;
    }

    private CompletableFuture<Health> runCheck() {
        long started = clock.getAsLong();
        LumenSettings.Voice voice = voiceSeen;
        String line = acknowledgementText(address);
        return CompletableFuture.supplyAsync(() -> {
            // A download unpacking the runtime holds this while it does: the check waits, rather than run a program
            // half written, and a download that starts now waits for the check's version run to end.
            Lock unpacking = paths.preparation().lock();
            unpacking.lock();
            try {
                return prepareAndRunVersion();
            } finally {
                unpacking.unlock();
            }
        }, work).thenCompose(step -> {
            if (step.done() != null) {
                return CompletableFuture.completedFuture(step.done());
            }
            List<String> detail = new ArrayList<>();
            detail.add("sherpa-onnx " + step.versions().sherpaOnnx() + " with ONNX Runtime "
                    + step.versions().onnxRuntime() + ".");
            detail.add(step.prepared());
            if (!Files.isRegularFile(paths.kokoro().resolve("model.onnx"))) {
                detail.add("Kokoro is not downloaded, so nothing was spoken; the wake word and push-to-talk can"
                        + " still hear.");
                return CompletableFuture.completedFuture(ready(step.versions(), detail));
            }
            VoiceSettings settings = convert(voice).withEnabled(true);
            long speaking = clock.getAsLong();
            return synthesizer().synthesize(line, settings, CancelToken.NONE).handle((pcm, error) -> {
                if (error != null) {
                    return failed(error, step.versions().sherpaOnnx(), step.versions().onnxRuntime());
                }
                if (pcm.peak() < SPOKEN_PEAK) {
                    IOException silent = new IOException("Kokoro synthesized \"" + line + "\" to "
                            + pcm.durationMillis() + " ms with a peak of " + pcm.peak() + ", which is silence");
                    return failed(silent, step.versions().sherpaOnnx(), step.versions().onnxRuntime());
                }
                keepAcknowledgement(acknowledgementKey(voice, line), pcm);
                detail.add(String.format(Locale.ROOT, "Kokoro (%s) spoke a %.1f s test line in %d ms; the whole"
                        + " check took %d ms.", settings.voiceId(), pcm.durationSeconds(),
                        clock.getAsLong() - speaking, clock.getAsLong() - started));
                return ready(step.versions(), detail);
            });
        });
    }

    /** The check's first half: the runtime made ready to run, and its version program asked what it loads. */
    private Step prepareAndRunVersion() {
        String prepared;
        try {
            Files.createDirectories(paths.temporary());
            prepared = paths.preparation().prepare();
        } catch (IOException | RuntimeException damaged) {
            return new Step(failed(damaged, "", ""), null, "");
        }
        if (!Files.isRegularFile(paths.version())) {
            String detail = prepared + "\n" + paths.version() + " is not there.";
            healthCause = new VoiceProblem.VoiceUnavailableException("the speech runtime is not downloaded yet",
                    detail);
            return new Step(new Health(Health.State.MISSING, "The speech runtime is not downloaded yet.", detail,
                    "", ""), null, prepared);
        }
        try {
            SherpaRuntimeCheck.Versions versions = SherpaRuntimeCheck.run(runner, paths.version(), paths.libraries(),
                    paths.temporary(), CancelToken.NONE);
            return new Step(null, versions, prepared);
        } catch (IOException | RuntimeException broken) {
            return new Step(failed(broken, "", ""), null, prepared);
        }
    }

    /** What the check's first half left: a finished outcome, or the versions to go on with. */
    private record Step(Health done, SherpaRuntimeCheck.Versions versions, String prepared) {
    }

    private static Health ready(SherpaRuntimeCheck.Versions versions, List<String> detail) {
        return new Health(Health.State.READY, "The speech runtime is ready.", String.join("\n", detail),
                versions.sherpaOnnx(), versions.onnxRuntime());
    }

    private Health failed(Throwable error, String sherpa, String ort) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause()
                : error;
        healthCause = cause;
        VoiceProblem problem = VoiceProblem.of(VoiceProblem.Stage.RUNTIME, cause).orElse(new VoiceProblem(
                VoiceProblem.Stage.RUNTIME, "The speech runtime check was cancelled.", ""));
        String loaded = cause instanceof VoiceProblem.IncompatibleRuntimeException incompatible ? incompatible.loaded()
                : ort;
        return new Health(Health.State.FAILED, problem.headline(), problem.detail(), sherpa, loaded);
    }

    /** @return the failure a use of {@code stage} fails with while the runtime is not ready */
    private Throwable unready(Health now) {
        Throwable cause = healthCause;
        return cause != null ? cause : new VoiceProblem.VoiceUnavailableException(now.state() == Health.State.CHECKING
                ? "the speech runtime is still being checked" : "the speech runtime is not ready", now.detail());
    }

    // --------------------------------------------------------------------------------------------------------------
    // The wake word
    // --------------------------------------------------------------------------------------------------------------

    @Override
    public void useWakeEvents(WakeEvents events) {
        this.wakeEvents = events;
    }

    @Override
    public void useSettings(LumenSettings settings) {
        Objects.requireNonNull(settings, "settings");
        LumenSettings.Voice before = voiceSeen;
        String addressBefore = address;
        voiceSeen = settings.voice();
        address = settings.persona().address();
        if (!before.equals(settings.voice()) || !addressBefore.equals(address)) {
            warmAcknowledgement();
        }
        warmIfDue();
    }

    @Override
    public void wake(boolean wanted, boolean enabled) {
        warmIfDue();
        WakeWordListener listener;
        boolean turnedOn;
        synchronized (this) {
            turnedOn = enabled && !wakeEnabled;
            wakeEnabled = enabled;
            wakeWanted = wanted;
            if (wake == null && !wanted) {
                return;
            }
            listener = wakeListener();
        }
        // While it listens the files are known to be there. Otherwise they are looked for each tick it is wanted: five
        // stat calls, cheap enough, and a download that finishes is picked up on the next tick.
        boolean files = listener.listening() || (wanted && wakeUnavailable().isEmpty());
        if (wanted && files && !health.ready()) {
            // Turning the wake word on again is the player asking for another try after a failed check.
            checkHealth(turnedOn && health.state() == Health.State.FAILED);
            Health now = health;
            if (now.state() == Health.State.FAILED || now.state() == Health.State.MISSING) {
                VoiceProblem.of(VoiceProblem.Stage.WAKE_WORD, unready(now)).ifPresent(this::report);
            }
        }
        listener.update(wanted && files && health.ready(), enabled);
    }

    @Override
    public boolean wakeListening() {
        // Never into the listener while holding this object: its events take this object under the listener's lock.
        WakeWordListener listener;
        synchronized (this) {
            listener = wake;
        }
        return listener != null && listener.listening();
    }

    @Override
    public String wakeStatus() {
        WakeWordListener listener;
        synchronized (this) {
            listener = wake;
        }
        if (listener != null && listener.listening()) {
            return listener.status();
        }
        Health now = health;
        if (wakeWanted && !now.ready() && now.state() != Health.State.UNCHECKED) {
            return now.state() == Health.State.CHECKING ? "checking the speech runtime first"
                    : "not listening: " + now.headline();
        }
        return listener == null ? "off" : listener.status();
    }

    // --------------------------------------------------------------------------------------------------------------
    // Push-to-talk
    // --------------------------------------------------------------------------------------------------------------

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
        // The check runs while the player speaks, so the transcription need not wait for it on release.
        checkHealth(false);
    }

    @Override
    public double level() {
        return microphone.level();
    }

    @Override
    public synchronized CompletableFuture<String> stopListening() {
        Pcm clip = microphone.stop();
        CancelToken token = transcription;
        long released = clock.getAsLong();
        if (clip.durationMillis() >= SILENT_CLIP_MILLIS && clip.peak() <= VoiceProblem.SILENT_PEAK) {
            // A working microphone hears at least the chime that opened it; this one heard nothing at all.
            return CompletableFuture.failedFuture(new VoiceProblem.SilentMicrophoneException(clip.durationMillis()));
        }
        return checkHealth(false).thenCompose(now -> {
            if (!now.ready()) {
                return CompletableFuture.<String>failedFuture(unready(now));
            }
            return recognizer().transcribe(clip, token);
        }).whenComplete((text, failure) -> {
            if (failure == null) {
                cleared(VoiceProblem.Stage.RECOGNITION);
                LOG.debug("push-to-talk: {} ms heard, transcribed {} ms after release", clip.durationMillis(),
                        clock.getAsLong() - released);
            } else {
                VoiceProblem.of(VoiceProblem.Stage.RECOGNITION, failure).ifPresent(problem -> LOG.warn("{}\n{}",
                        problem.headline(), problem.detail()));
            }
        });
    }

    @Override
    public synchronized void discardListening() {
        transcription.cancel();
        microphone.stop();
    }

    @Override
    public void chime(LumenSettings.Voice settings) {
        voiceSeen = settings;
        if (settings.chime()) {
            playCue(Chime.clip(), settings.volume(), "chime", false);
        }
    }

    // --------------------------------------------------------------------------------------------------------------
    // Speech
    // --------------------------------------------------------------------------------------------------------------

    @Override
    public CompletableFuture<Spoken> speak(String text, LumenSettings.Voice settings) {
        Objects.requireNonNull(text, "text");
        return say(text, settings, false).whenComplete((spoken, error) -> {
            if (spoken != null && spoken.outcome() == Spoken.Outcome.FAILED) {
                report(new VoiceProblem(VoiceProblem.Stage.SPEECH, spoken.headline(), spoken.detail()));
            } else if (spoken != null && spoken.played()) {
                cleared(VoiceProblem.Stage.SPEECH);
                cleared(VoiceProblem.Stage.PLAYBACK);
            }
        });
    }

    @Override
    public void stopSpeaking() {
        speech.incrementAndGet();
        speaker().cancel();
        subtitle = null;
    }

    @Override
    public CompletableFuture<Spoken> preview(LumenSettings.Voice settings) {
        return say(Speaker.PREVIEW_LINE, settings, true).whenComplete((spoken, error) -> {
            if (spoken != null) {
                LOG.info("voice preview ({}): {}{}", settings.voiceId(), spoken.headline(),
                        spoken.detail().isEmpty() ? "" : "\n" + spoken.detail());
            }
        });
    }

    /**
     * Speaks once the runtime has passed its check: a reply, or the preview, which is spoken whether replies are on
     * or not and asks for a fresh check when the last one failed (pressing Preview is the player asking to try).
     */
    private CompletableFuture<Spoken> say(String text, LumenSettings.Voice settings, boolean preview) {
        Objects.requireNonNull(settings, "settings");
        voiceSeen = settings;
        long mine = speech.incrementAndGet();
        Optional<String> missing = unavailable();
        if (missing.isPresent()) {
            VoiceProblem problem = VoiceProblem.of(VoiceProblem.Stage.SPEECH,
                    new VoiceProblem.VoiceUnavailableException("the speech runtime is not downloaded yet",
                            missing.get())).orElseThrow();
            return CompletableFuture.completedFuture(new Spoken(Spoken.Outcome.FAILED, problem.headline(),
                    problem.detail()));
        }
        boolean retry = preview && health.state() == Health.State.FAILED;
        return checkHealth(retry).thenCompose(now -> {
            if (speech.get() != mine) {
                return CompletableFuture.completedFuture(new Spoken(Spoken.Outcome.CANCELLED,
                        "Something else was said first.", ""));
            }
            if (!now.ready()) {
                VoiceProblem problem = VoiceProblem.of(VoiceProblem.Stage.SPEECH, unready(now)).orElseThrow();
                return CompletableFuture.completedFuture(new Spoken(Spoken.Outcome.FAILED, problem.headline(),
                        problem.detail()));
            }
            VoiceSettings voice = convert(settings);
            Speaker.Reply reply = preview ? speaker().preview(voice) : speaker().speak(text, voice);
            return reply.done().thenApply(LocalVoice::spoken);
        });
    }

    /** A {@link Speaker.Result} as the screens are told it. */
    static Spoken spoken(Speaker.Result result) {
        return switch (result.outcome()) {
            case SPOKEN -> new Spoken(Spoken.Outcome.PLAYED, "Played.", "");
            case CANCELLED -> new Spoken(Spoken.Outcome.CANCELLED, "Stopped before it finished.", result.detail());
            case DISABLED -> new Spoken(Spoken.Outcome.DISABLED, "Spoken replies are off.", "");
            case NOTHING_TO_SAY -> new Spoken(Spoken.Outcome.NOTHING_TO_SAY, "There was nothing to say aloud.",
                    result.detail());
            case UNAVAILABLE -> {
                VoiceProblem problem = VoiceProblem.of(VoiceProblem.Stage.PLAYBACK, result.detail());
                yield new Spoken(Spoken.Outcome.FAILED, problem.headline(), problem.detail());
            }
            case FAILED -> {
                VoiceProblem problem = result.cause() == null
                        ? VoiceProblem.of(VoiceProblem.Stage.SPEECH, result.detail())
                        : VoiceProblem.of(VoiceProblem.Stage.SPEECH, result.cause()).orElse(VoiceProblem.of(
                                VoiceProblem.Stage.SPEECH, result.detail()));
                yield new Spoken(Spoken.Outcome.FAILED, problem.headline(), problem.detail());
            }
        };
    }

    @Override
    public Optional<String> subtitle() {
        Speaker.Subtitle shown = subtitle;
        if (shown == null || System.currentTimeMillis() - subtitleShownAt > shown.durationMillis() + 500) {
            return Optional.empty();
        }
        return Optional.of(shown.text());
    }

    // --------------------------------------------------------------------------------------------------------------
    // Cues: the chime and the acknowledgement
    // --------------------------------------------------------------------------------------------------------------

    /**
     * What Lumen says to its name said alone.
     *
     * @param address the persona's form of address, such as "Captain", or empty
     * @return "Yes?" or "Yes, Captain?"
     */
    static String acknowledgementText(String address) {
        String cleaned = address == null ? "" : address.strip();
        return cleaned.isEmpty() ? "Yes?" : "Yes, " + cleaned + "?";
    }

    private static String acknowledgementKey(LumenSettings.Voice voice, String line) {
        return voice.voiceId() + "|" + voice.speed() + "|" + line;
    }

    /**
     * @return which cue is sounding, or its echo dying away, for the wake word to hear the room through: the
     *     acknowledgement wins over the chime, since a voice cannot be told from it
     */
    WakeWordListener.Cue cue() {
        long now = clock.getAsLong();
        if (spokenCuesPlaying.get() > 0 || now < spokenQuietUntil) {
            return WakeWordListener.Cue.SPEECH;
        }
        if (chimesPlaying.get() > 0 || now < chimeQuietUntil) {
            return WakeWordListener.Cue.CHIME;
        }
        return WakeWordListener.Cue.NONE;
    }

    private void playCue(Pcm clip, double volume, String label, boolean spoken) {
        AtomicInteger playing = spoken ? spokenCuesPlaying : chimesPlaying;
        playing.incrementAndGet();
        AudioPlayer.Playback playback;
        try {
            playback = player.play(clip, volume, label);
        } catch (RuntimeException refused) {
            playing.decrementAndGet();
            LOG.warn("the {} could not be queued: {}", label, refused.toString());
            return;
        }
        playback.finished().whenComplete((outcome, error) -> {
            // The quiet after it is set before the count falls, so the wake word never hears a gap between them.
            long quiet = clock.getAsLong() + CUE_TAIL_MILLIS;
            if (spoken) {
                spokenQuietUntil = Math.max(spokenQuietUntil, quiet);
            } else {
                chimeQuietUntil = Math.max(chimeQuietUntil, quiet);
            }
            playing.decrementAndGet();
            if (outcome == AudioPlayer.Outcome.UNAVAILABLE) {
                report(VoiceProblem.of(VoiceProblem.Stage.PLAYBACK, player.availability().reason()));
            }
        });
    }

    /** Plays the acknowledgement, when it is on and already made for the voice and address in use. */
    private void acknowledge() {
        LumenSettings.Voice voice = voiceSeen;
        if (!voice.acknowledge() || !health.ready() || unavailable().isPresent()) {
            return;
        }
        CompletableFuture<Pcm> made = acknowledgementFor(voice, acknowledgementText(address));
        Pcm clip = made.isDone() && !made.isCompletedExceptionally() ? made.join() : null;
        if (clip == null) {
            LOG.debug("the acknowledgement is not made yet; Lumen listens without it");
            return;
        }
        playCue(clip, voice.volume(), "acknowledgement", true);
    }

    /**
     * Asks for the acknowledgement to be made ahead of time, once the settings have stood still for
     * {@value #ACKNOWLEDGEMENT_SETTLE_MILLIS} ms: a speed dragged through thirty values on a slider asks thirty times,
     * and only the last is made. {@link #warmIfDue} makes it, from the client's ticks.
     */
    private void warmAcknowledgement() {
        warmAt = clock.getAsLong() + ACKNOWLEDGEMENT_SETTLE_MILLIS;
    }

    /** Makes the acknowledgement when it was asked for and the settings have since stood still. */
    private void warmIfDue() {
        if (clock.getAsLong() < warmAt) {
            return;
        }
        warmAt = Long.MAX_VALUE;
        LumenSettings.Voice voice = voiceSeen;
        if (voice.wakeWord() && voice.acknowledge() && health.ready() && unavailable().isEmpty()) {
            acknowledgementFor(voice, acknowledgementText(address));
        }
    }

    private synchronized CompletableFuture<Pcm> acknowledgementFor(LumenSettings.Voice voice, String line) {
        String key = acknowledgementKey(voice, line);
        if (key.equals(acknowledgementKey) && acknowledgement != null && !acknowledgement.isCompletedExceptionally()) {
            return acknowledgement;
        }
        acknowledgementKey = key;
        long started = clock.getAsLong();
        // One at a time: the one for settings that have since changed is stopped, not left to hold a voice thread. It
        // is stopped off this thread, which may hold the wake word's lock: stopping a process can wait for it to exit.
        CancelToken stale = acknowledgementCancel;
        CompletableFuture.runAsync(stale::cancel);
        acknowledgementCancel = new CancelToken();
        acknowledgement = synthesizer().synthesize(line, convert(voice).withEnabled(true), acknowledgementCancel);
        acknowledgement.whenComplete((pcm, error) -> {
            if (error != null) {
                VoiceProblem.of(VoiceProblem.Stage.SPEECH, error).ifPresent(this::report);
            } else {
                LOG.debug("acknowledgement \"{}\" made in {} ms", line, clock.getAsLong() - started);
            }
        });
        return acknowledgement;
    }

    private synchronized void keepAcknowledgement(String key, Pcm clip) {
        acknowledgementKey = key;
        acknowledgement = CompletableFuture.completedFuture(clip);
    }

    // --------------------------------------------------------------------------------------------------------------
    // Failures
    // --------------------------------------------------------------------------------------------------------------

    /** Logs a problem, and tells the conversation the first time it happens until its stage works again. */
    private void report(VoiceProblem problem) {
        if (reported.putIfAbsent(problem.headline(), problem.stage()) != null) {
            LOG.debug("again: {}", problem.headline());
            return;
        }
        LOG.warn("{}\n{}", problem.headline(), problem.detail());
        WakeEvents to = wakeEvents;
        if (to != null) {
            to.problem(problem.headline(), problem.detailLines());
        }
    }

    private void cleared(VoiceProblem.Stage stage) {
        reported.values().removeIf(stage::equals);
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

    // --------------------------------------------------------------------------------------------------------------
    // Parts, made when first needed
    // --------------------------------------------------------------------------------------------------------------

    private synchronized SherpaKokoroSynthesizer synthesizer() {
        if (synthesizer == null) {
            synthesizer = new SherpaKokoroSynthesizer(SherpaKokoroSynthesizer.Config.of(paths.synthesizer(),
                    paths.libraries(), paths.kokoro(), paths.temporary()), runner, work,
                    note -> LOG.info("speech: {}", note));
        }
        return synthesizer;
    }

    private synchronized Speaker speaker() {
        if (speaker == null) {
            speaker = new Speaker(synthesizer(), player, shown -> {
                subtitle = shown;
                subtitleShownAt = System.currentTimeMillis();
            });
        }
        return speaker;
    }

    private synchronized WakeWordListener wakeListener() {
        if (wake == null) {
            MicrophoneCapture capture = new MicrophoneCapture(microphones, runnable -> {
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
            }, this::cue, clock, relay(), new UtteranceDetector());
        }
        return wake;
    }

    /** The listener's events: the chime and the acknowledgement here, then to whoever {@link #useWakeEvents} named. */
    private WakeWordListener.Events relay() {
        return new WakeWordListener.Events() {
            @Override
            public void listening() {
                cleared(VoiceProblem.Stage.MICROPHONE);
                cleared(VoiceProblem.Stage.WAKE_WORD);
                WakeEvents to = wakeEvents;
                if (to != null) {
                    to.listening();
                }
            }

            @Override
            public void woke() {
                LumenSettings.Voice voice = voiceSeen;
                if (voice.chime()) {
                    playCue(Chime.clip(), voice.volume(), "chime", false);
                }
                LOG.info("wake word heard");
                WakeEvents to = wakeEvents;
                if (to != null) {
                    to.woke();
                }
            }

            @Override
            public void awaiting() {
                acknowledge();
                WakeEvents to = wakeEvents;
                if (to != null) {
                    to.awaiting();
                }
            }

            @Override
            public void order(String text) {
                cleared(VoiceProblem.Stage.RECOGNITION);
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

            @Override
            public void problem(VoiceProblem problem) {
                report(problem);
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
