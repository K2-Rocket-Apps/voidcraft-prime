package dev.voidcraft.client.lumen;

import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * What Lumen's screens need from the player's machine (ADR-0136 D10, D11): the key vault, the local model runtime and
 * the voice runtime. Three narrow seams, so the screens and push-to-talk are written once against them and each runtime
 * is tested on its own.
 */
public final class LumenServices {

    /** API keys in the operating system's credential store, or for this session only. */
    public interface KeyVault {

        /**
         * @param account such as {@code gemini}
         * @return whether a key is stored for it
         */
        boolean has(String account);

        /**
         * @param account the account
         * @return its key, read when a request is made
         */
        Optional<String> read(String account);

        /**
         * @param account the account
         * @param secret the key, which is never logged or shown again
         * @return whether it was stored
         */
        boolean write(String account, String secret);

        /**
         * @param account the account
         * @return whether a key was removed
         */
        boolean delete(String account);

        /** @return where keys are kept, for the settings screen: "macOS Keychain", "this session only" */
        String describe();
    }

    /** The local model runtime: what this machine can run, what it would download, and the running server. */
    public interface LocalRuntime {

        /**
         * One local model the player may choose.
         *
         * @param id its catalog id
         * @param name its display name
         * @param downloadBytes what is left to download for it, 0 when it is ready
         * @param audio whether it takes speech directly
         * @param recommended whether this machine is advised to run it
         */
        record Model(String id, String name, long downloadBytes, boolean audio, boolean recommended) {

            public Model {
                Objects.requireNonNull(id, "id");
                Objects.requireNonNull(name, "name");
            }
        }

        /**
         * One file a download would fetch, shown to the player before they approve it.
         *
         * @param name the file
         * @param host where it comes from
         * @param bytes its size
         * @param licence its licence
         */
        record PlannedFile(String name, String host, long bytes, String licence) {

            public PlannedFile {
                Objects.requireNonNull(name, "name");
                Objects.requireNonNull(host, "host");
                Objects.requireNonNull(licence, "licence");
            }
        }

        /** @return this machine, in a line: cores, memory, disk, GPU */
        String hardware();

        /** @return the models offered, recommended ones marked */
        List<Model> models();

        /**
         * @param modelId a model
         * @return every file its download would fetch: the runtime, the model, and the speech models when voice is on
         */
        List<PlannedFile> plan(String modelId);

        /**
         * Downloads exactly the planned files, after the player approved that plan.
         *
         * @param modelId the model
         * @param approved the plan the player saw and approved
         * @param progress told of progress, between 0 and 1, with a line of status
         * @param cancel stops it and removes partial files
         * @return when done
         */
        CompletableFuture<Void> download(String modelId, List<PlannedFile> approved, Progress progress,
                CancelToken cancel);

        /**
         * Starts the model server outside the game.
         *
         * @param settings the local settings (model, thinking, threads)
         * @return when it answers its health check
         */
        CompletableFuture<Void> start(LumenSettings.Local settings);

        /** Stops the model server. */
        void stop();

        /** @return a line of status: stopped, starting, running at a speed, or why it failed */
        String status();

        /** @return the running server's base address */
        Optional<java.net.URI> endpoint();

        /** @return the key the running local model requires of every request, while it runs */
        default Optional<String> apiKey() {
            return Optional.empty();
        }

        /**
         * Measures the running model.
         *
         * @return a line describing its speed
         */
        CompletableFuture<String> benchmark();
    }

    /** Progress of long work. */
    @FunctionalInterface
    public interface Progress {
        /**
         * @param fraction 0 to 1
         * @param line what is happening
         */
        void update(double fraction, String line);
    }

    /** Push-to-talk and spoken replies. */
    public interface Voice {

        /**
         * One voice.
         *
         * @param id such as {@code af_heart}
         * @param name its display name
         */
        record Choice(String id, String name) {

            public Choice {
                Objects.requireNonNull(id, "id");
                Objects.requireNonNull(name, "name");
            }
        }

        /**
         * The speech runtime's state for the Voice tab (Issue #526): whether its files are here, whether its programs
         * start, and the versions they reported. It is checked once a session, off the game's thread, before its first
         * use (sherpa-onnx's version program, then one short real synthesis when Kokoro is installed), and again on
         * {@link #checkHealth(boolean) request}.
         *
         * @param state where the check is
         * @param headline one sentence for the screen
         * @param detail everything known, one fact a line: what was repaired, the versions, the failure's output
         * @param sherpaOnnx the sherpa-onnx version its program reported, empty until it has
         * @param onnxRuntime the ONNX Runtime version that loaded, empty until reported
         */
        record Health(State state, String headline, String detail, String sherpaOnnx, String onnxRuntime) {

            /** Where the check is. */
            public enum State {
                /** Not checked yet this session. */
                UNCHECKED,
                /** Being checked now. */
                CHECKING,
                /** Checked: its programs start and it spoke. */
                READY,
                /** Its programs or models are not downloaded. */
                MISSING,
                /** It is here but does not work; the headline and detail say why. */
                FAILED
            }

            /** Before any check. */
            public static final Health UNCHECKED = new Health(State.UNCHECKED,
                    "The speech runtime has not been checked yet.", "", "", "");

            public Health {
                Objects.requireNonNull(state, "state");
                Objects.requireNonNull(headline, "headline");
                Objects.requireNonNull(detail, "detail");
                Objects.requireNonNull(sherpaOnnx, "sherpaOnnx");
                Objects.requireNonNull(onnxRuntime, "onnxRuntime");
            }

            /** @return whether the runtime passed its check */
            public boolean ready() {
                return state == State.READY;
            }

            /** @return the detail, one line an element, for a chat entry's detail */
            public List<String> detailLines() {
                return detail.lines().filter(line -> !line.isBlank()).map(String::strip).toList();
            }
        }

        /**
         * How a spoken line ended (Issue #526), for the screen that asked for it: a preview is reported played only
         * once its sound has been written to the output line and drained.
         *
         * @param outcome how it ended
         * @param headline one sentence for the screen: "Played.", or what went wrong
         * @param detail everything known about a failure, one fact a line; empty otherwise
         */
        record Spoken(Outcome outcome, String headline, String detail) {

            /** How it ended. */
            public enum Outcome {
                /** Every sentence reached the speaker. */
                PLAYED,
                /** Something else was said, or speech was stopped, first. */
                CANCELLED,
                /** Spoken replies are off. */
                DISABLED,
                /** There was nothing speakable in it. */
                NOTHING_TO_SAY,
                /** It could not be spoken or played; the headline says why. */
                FAILED
            }

            public Spoken {
                Objects.requireNonNull(outcome, "outcome");
                Objects.requireNonNull(headline, "headline");
                Objects.requireNonNull(detail, "detail");
            }

            /** @return whether it was heard */
            public boolean played() {
                return outcome == Outcome.PLAYED;
            }

            /** @return the detail, one line an element */
            public List<String> detailLines() {
                return detail.lines().filter(line -> !line.isBlank()).map(String::strip).toList();
            }
        }

        /** @return why voice cannot run here, empty when it can */
        Optional<String> unavailable();

        /** @return the speech runtime's state as last checked; {@link Health#UNCHECKED} before the first check */
        default Health health() {
            return new Health(Health.State.MISSING, "This machine has no speech runtime.", "", "", "");
        }

        /**
         * Checks the speech runtime, off the game's thread: on Windows its libraries are first put beside its programs
         * (an install from before Issue #526 is repaired in place, with nothing downloaded), then sherpa-onnx's version
         * program is run and the ONNX Runtime it loaded is checked, then, when Kokoro is installed, one short line is
         * synthesized. Call it after a speech download finishes.
         *
         * @param again whether to check again even when this session's check is done
         * @return the outcome; the check already running, when one is
         */
        default CompletableFuture<Health> checkHealth(boolean again) {
            return CompletableFuture.completedFuture(health());
        }

        /** @return the voices offered */
        List<Choice> voices();

        /**
         * The player's settings, for what the voice plays without being asked: the activation chime, the spoken
         * acknowledgement and its voice and form of address. The wake word's client passes them once a client tick.
         *
         * @param settings the player's settings now
         */
        default void useSettings(LumenSettings settings) {
        }

        /**
         * Plays the activation chime, when the player has it on: push-to-talk calls it as the microphone opens.
         *
         * @param settings the player's voice settings
         */
        default void chime(LumenSettings.Voice settings) {
        }

        /** Starts listening, while push-to-talk is held. */
        void startListening();

        /** @return the microphone level while listening, 0 to 1 */
        double level();

        /**
         * Stops listening.
         *
         * @return what was said
         */
        CompletableFuture<String> stopListening();

        /**
         * Stops listening and throws the recording away, untranscribed: push-to-talk let go of by a disconnect or a
         * setting rather than by the player.
         */
        default void discardListening() {
            stopListening().cancel(true);
        }

        /**
         * Speaks a reply, stopping any earlier one. A reply that cannot be spoken is still on screen; why is also
         * reported once to the {@link WakeEvents#problem problem} receiver, not again for every reply that fails the
         * same way.
         *
         * @param text what to say
         * @param settings the player's voice settings
         * @return how it ended
         */
        CompletableFuture<Spoken> speak(String text, LumenSettings.Voice settings);

        /** Stops speaking at once. */
        void stopSpeaking();

        /**
         * Speaks a sample line in a voice, whether or not replies are spoken. It completes {@link Spoken.Outcome#PLAYED}
         * only once the sound has reached the output line; otherwise with what went wrong.
         *
         * @param settings the voice, speed and volume to try
         * @return how it ended
         */
        CompletableFuture<Spoken> preview(LumenSettings.Voice settings);

        /** @return the sentence being spoken now, for subtitles, empty when silent */
        Optional<String> subtitle();

        /**
         * What the wake word tells the player (Issue #522, ADR-0139). Called on whichever thread heard it; an
         * implementation hands each event to the game's thread and does nothing slow.
         */
        interface WakeEvents {

            /** The microphone opened for the wake word. */
            void listening();

            /** The wake word was heard; what followed is being transcribed. */
            void woke();

            /** The wake word was said alone; the next sentence is the order. */
            void awaiting();

            /**
             * @param text the order after the wake word, for Lumen as if it were said with push-to-talk
             */
            void order(String text);

            /**
             * @param text a line for the conversation, such as why the wake word is not listening
             */
            void notice(String text);

            /**
             * A voice failure (Issue #526): the wake word's, push-to-talk's transcription, a reply that could not be
             * spoken or played, a microphone that will not open, or the runtime's own check. Each is reported once,
             * not every time it recurs.
             *
             * @param headline one sentence for the conversation, such as "Voice recognition is unavailable: the speech
             *     runtime could not start."
             * @param detail the technical detail, one line an element
             */
            default void problem(String headline, List<String> detail) {
                notice(headline);
            }
        }

        /** @return why the wake word cannot run here, empty when it can */
        default Optional<String> wakeUnavailable() {
            return Optional.of("this voice runtime has no wake word.");
        }

        /**
         * Says where the wake word's events go; until then they are dropped.
         *
         * @param events the receiver
         */
        default void useWakeEvents(WakeEvents events) {
        }

        /**
         * Once a client tick: whether the wake word should be listening now. When it should not, the microphone is
         * closed and everything heard is dropped.
         *
         * @param wanted whether it should listen
         * @param enabled whether the player has it turned on at all; only turning it off forgets a failure
         */
        default void wake(boolean wanted, boolean enabled) {
        }

        /** @return whether the microphone is open for the wake word */
        default boolean wakeListening() {
            return false;
        }

        /** @return a line of the wake word's state, for the settings screen */
        default String wakeStatus() {
            return "off";
        }
    }

    private LumenServices() {
    }
}
