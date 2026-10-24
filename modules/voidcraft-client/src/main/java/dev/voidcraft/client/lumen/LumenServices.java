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

        /**
         * One graphics adapter, as the settings screen lists it.
         *
         * @param name what its driver calls it; the value {@link LumenSettings.Local#device()} takes to choose it
         * @param description its kind, memory, free memory, driver and whether Vulkan sees it, in one line
         * @param used whether the recommendation runs the model on it
         * @param reason why it is or is not used, such as "Vulkan, all layers on the GPU." or "not used: integrated,
         *     it shares system memory, and the NVIDIA GeForce RTX 4070 Laptop GPU is faster."
         */
        record Adapter(String name, String description, boolean used, String reason) {

            public Adapter {
                Objects.requireNonNull(name, "name");
                Objects.requireNonNull(description, "description");
                Objects.requireNonNull(reason, "reason");
            }
        }

        /**
         * What the running model really is, read back from {@code llama-server}'s own startup log rather than from
         * what was asked of it.
         *
         * @param state {@code stopped}, {@code starting}, {@code ready}, {@code restarting} or {@code failed}
         * @param model the model it loaded: the catalog's name and the file's own name
         * @param backend the build and how it is used: {@code processor build}, {@code Vulkan}, {@code Metal}, or a
         *     GPU build kept on the processor
         * @param device where its weights went, such as {@code NVIDIA GeForce RTX 4070 Laptop GPU (Vulkan0)} or
         *     {@code processor}
         * @param offload one line, such as {@code 43/43 layers on NVIDIA GeForce RTX 4070 Laptop GPU (Vulkan0), 3150
         *     MiB of GPU memory}; {@code ""} until the server has loaded the model
         * @param gpuLayers the layers on a GPU, -1 until known
         * @param layers the model's layers, -1 until known
         * @param speed the last benchmark, {@code ""} before one
         * @param problem why a GPU that was asked for is not used, or only partly, why another build runs than the
         *     one recommended, or why the server failed; {@code ""} when there is nothing to explain
         */
        record RunState(String state, String model, String backend, String device, String offload, int gpuLayers,
                int layers, String speed, String problem) {

            public RunState {
                Objects.requireNonNull(state, "state");
                Objects.requireNonNull(model, "model");
                Objects.requireNonNull(backend, "backend");
                Objects.requireNonNull(device, "device");
                Objects.requireNonNull(offload, "offload");
                Objects.requireNonNull(speed, "speed");
                Objects.requireNonNull(problem, "problem");
            }
        }

        /** @return the recommendation's headline, such as "Suggested: Gemma 4 E4B (4-bit) on the ... (Vulkan, ...)" */
        default String advice() {
            return "";
        }

        /** @return why the recommendation chose what it did, one sentence each */
        default List<String> adviceReasons() {
            return List.of();
        }

        /** @return every graphics adapter found, with what the recommendation decided for it */
        default List<Adapter> adapters() {
            return List.of();
        }

        /** @return what each source of the graphics scan said (Windows, nvidia-smi, vulkaninfo), one line each */
        default List<String> scanNotes() {
            return List.of();
        }

        /** @return whether the graphics scan is running; {@link #adapters()} and the advice change when it ends */
        default boolean scanning() {
            return false;
        }

        /** @return the graphics scan run again, done when it ends */
        default CompletableFuture<Void> rescan() {
            return CompletableFuture.completedFuture(null);
        }

        /** @return the backends this platform can run, {@link LumenSettings.Backend#AUTO} first */
        default List<LumenSettings.Backend> backends() {
            return List.of(LumenSettings.Backend.AUTO, LumenSettings.Backend.CPU);
        }

        /** @return the GPUs that may be named in {@link LumenSettings.Local#device()} ({@code ""} means automatic) */
        default List<String> devices() {
            return List.of();
        }

        /**
         * @param settings the local settings
         * @return the plan id that downloads the {@code llama-server} build these settings need, when it is not
         *     installed yet (pass it to {@link #plan}); empty when it is
         */
        default Optional<String> runtimePlan(LumenSettings.Local settings) {
            return Optional.empty();
        }

        /** @return what the running model really is; {@link #status()} is the same in one line */
        default RunState runState() {
            return new RunState(status(), "", "", "", "", -1, -1, "", "");
        }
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
