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

        /** @return why voice cannot run here, empty when it can */
        Optional<String> unavailable();

        /** @return the voices offered */
        List<Choice> voices();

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
         * Speaks a reply, stopping any earlier one.
         *
         * @param text what to say
         * @param settings the player's voice settings
         */
        void speak(String text, LumenSettings.Voice settings);

        /** Stops speaking at once. */
        void stopSpeaking();

        /**
         * Speaks a sample line in a voice.
         *
         * @param settings the voice to try
         */
        void preview(LumenSettings.Voice settings);

        /** @return the sentence being spoken now, for subtitles, empty when silent */
        Optional<String> subtitle();

        /**
         * What the wake word tells the player (Issue #522, ADR-0138). Called on whichever thread heard it; an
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
