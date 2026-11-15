package dev.voidcraft.client.lumen.settings;

import dev.voidcraft.client.lumen.agent.Persona;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One player's ship-computer settings (ADR-0136 D10 to D12), kept on their own machine and never sent to a server. An
 * API key is not here: it lives in the operating system's credential store, or for this session only.
 *
 * @param mode where answers come from
 * @param cloud which cloud provider, and which model
 * @param customUrl the player's own OpenAI-compatible endpoint, for {@link CloudProvider#CUSTOM}
 * @param local which local model, and how it runs
 * @param consented the cloud providers the player agreed to send conversations to, at {@link #CONSENT_VERSION}
 * @param voice spoken replies and push-to-talk
 * @param persona how Lumen speaks to this player
 * @param proactiveAlerts whether Lumen speaks up about alerts the player's HUD already shows
 * @param keepHistory whether the conversation is saved between sessions
 */
public record LumenSettings(Mode mode, Cloud cloud, String customUrl, Local local, Set<CloudProvider> consented,
        Voice voice, Persona persona, boolean proactiveAlerts, boolean keepHistory) {

    /**
     * The consent text's version. Raising it asks every player again, because what they agreed to has changed.
     */
    public static final int CONSENT_VERSION = 1;

    /** The longest model id or URL kept. */
    public static final int MAX_TEXT_CHARS = 256;

    /** The defaults: off until the player chooses, every switch at its least surprising setting. */
    public static final LumenSettings DEFAULTS = new LumenSettings(Mode.CONSOLE_ONLY,
            new Cloud(CloudProvider.GEMINI, CloudProvider.GEMINI.defaultModel()), "",
            new Local("gemma-4-e2b", false, 0), Set.of(), Voice.DEFAULTS, Persona.DEFAULT, true, true);

    /** Where answers come from. */
    public enum Mode {
        /** No model: the typed console only. */
        CONSOLE_ONLY,
        /** A model running on this machine, outside the game. */
        LOCAL,
        /** A cloud provider the player consented to. */
        CLOUD
    }

    /** A cloud provider. */
    public enum CloudProvider {
        /** Google's Gemini API. */
        GEMINI("gemini-2.5-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro"),
        /** OpenRouter. */
        OPENROUTER("google/gemma-4-26b-a4b-it", "google/gemma-4-26b-a4b-it", "google/gemma-4-31b-it"),
        /** Anthropic's Claude, through the native Messages API. */
        ANTHROPIC("claude-sonnet-5-5", "claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5",
                "claude-fable-5-1"),
        /** Mistral AI. */
        MISTRAL("mistral-large-latest", "mistral-large-latest", "mistral-medium-latest", "mistral-small-latest",
                "ministral-8b-latest"),
        /** An OpenAI-compatible endpoint the player names. */
        CUSTOM("model");

        private final String defaultModel;
        private final List<String> knownModels;

        CloudProvider(String defaultModel, String... knownModels) {
            this.defaultModel = defaultModel;
            this.knownModels = List.of(knownModels);
        }

        /**
         * @return the model ids the settings picker lists, the default among them; any other id can still be typed.
         *     Empty for an endpoint the player names, whose models are not known
         */
        public List<String> knownModels() {
            return knownModels;
        }

        /** @return the model offered first */
        public String defaultModel() {
            return defaultModel;
        }
    }

    /**
     * @param provider which provider
     * @param model its model id
     */
    public record Cloud(CloudProvider provider, String model) {

        public Cloud {
            Objects.requireNonNull(provider, "provider");
            model = Text.clean(model);
            if (model.isEmpty()) {
                model = provider.defaultModel();
            }
        }
    }

    /**
     * Where the local model runs (ADR-0136 D10): the recommendation's choice, or the player's override.
     */
    public enum Backend {
        /** What the recommendation chose for this machine. */
        AUTO,
        /** The processor only, whatever GPU the machine has. */
        CPU,
        /** A GPU through llama.cpp's Vulkan build (Windows and Linux on x64). */
        VULKAN,
        /** Apple silicon's GPU through llama.cpp's Metal build (macOS on arm64). */
        METAL
    }

    /**
     * @param model the catalog id of the local model
     * @param thinking whether it may think before answering (slower on a CPU)
     * @param threads threads it may use, 0 for the runtime's own choice
     * @param backend where it runs: the recommendation's choice or an override
     * @param device the GPU it runs on, by the name its driver gives it (such as {@code NVIDIA GeForce RTX 4070 Laptop
     *     GPU}); {@code ""} for the recommendation's choice
     * @param gpuLayers the layers put on the GPU, {@link #AUTO_LAYERS} for as many as its free memory holds
     */
    public record Local(String model, boolean thinking, int threads, Backend backend, String device, int gpuLayers) {

        /** {@link #gpuLayers()}: as many layers as the GPU's free memory holds, decided by llama.cpp at launch. */
        public static final int AUTO_LAYERS = -1;

        /** The most layers a number may name. */
        public static final int MAX_GPU_LAYERS = 999;

        public Local {
            model = Text.clean(model);
            if (threads < 0 || threads > 256) {
                throw new IllegalArgumentException("threads must be 0 to 256");
            }
            Objects.requireNonNull(backend, "backend");
            device = Text.clean(device);
            if (gpuLayers < AUTO_LAYERS || gpuLayers > MAX_GPU_LAYERS) {
                throw new IllegalArgumentException("GPU layers must be " + AUTO_LAYERS + " (automatic) to "
                        + MAX_GPU_LAYERS);
            }
        }

        /** The settings as they were before the backend could be chosen: the recommendation decides. */
        public Local(String model, boolean thinking, int threads) {
            this(model, thinking, threads, Backend.AUTO, "", AUTO_LAYERS);
        }

        /** @return these settings with another model */
        public Local withModel(String next) {
            return new Local(next, thinking, threads, backend, device, gpuLayers);
        }

        /** @return these settings with thinking on or off */
        public Local withThinking(boolean next) {
            return new Local(model, next, threads, backend, device, gpuLayers);
        }

        /** @return these settings with another thread limit, 0 for the runtime's own */
        public Local withThreads(int next) {
            return new Local(model, thinking, next, backend, device, gpuLayers);
        }

        /** @return these settings with another backend */
        public Local withBackend(Backend next) {
            return new Local(model, thinking, threads, next, device, gpuLayers);
        }

        /** @return these settings with another GPU, {@code ""} for the recommendation's */
        public Local withDevice(String next) {
            return new Local(model, thinking, threads, backend, next, gpuLayers);
        }

        /** @return these settings with another layer count, {@link #AUTO_LAYERS} for automatic */
        public Local withGpuLayers(int next) {
            return new Local(model, thinking, threads, backend, device, next);
        }
    }

    /**
     * @param speak whether replies are spoken aloud
     * @param pushToTalk whether the push-to-talk key listens
     * @param voiceId the Kokoro voice, such as {@code af_heart}
     * @param speed 0.5 to 2.0
     * @param volume 0.0 to 1.0
     * @param subtitles whether spoken replies are also shown as text
     * @param wakeWord whether saying "Lumen" aboard starts listening, without the push-to-talk key (Issue #522,
     *     ADR-0139); it keeps the microphone open while the player is aboard a ship whose computer works
     * @param chime whether a short activation chime plays when the wake word is heard and when push-to-talk opens
     *     (Issue #526); on by default
     * @param acknowledge whether Lumen answers its name said alone with a short spoken "Yes?" (with the persona's form
     *     of address, "Yes, Captain?"), before the order (Issue #526); on by default
     */
    public record Voice(boolean speak, boolean pushToTalk, String voiceId, double speed, double volume,
            boolean subtitles, boolean wakeWord, boolean chime, boolean acknowledge) {

        /**
         * Voice off, push-to-talk off, wake word off: all three need the local speech runtime. The chime and the
         * acknowledgement are on, for when they are turned on.
         */
        public static final Voice DEFAULTS = new Voice(false, false, "af_heart", 1.0, 0.8, true, false, true, true);

        public Voice {
            voiceId = Text.clean(voiceId);
            if (voiceId.isEmpty()) {
                voiceId = "af_heart";
            }
            if (!(speed >= 0.5 && speed <= 2.0)) {
                throw new IllegalArgumentException("speed must be 0.5 to 2.0");
            }
            if (!(volume >= 0.0 && volume <= 1.0)) {
                throw new IllegalArgumentException("volume must be 0.0 to 1.0");
            }
        }

        /** The settings as they were before the wake word: it stays off; the chime and acknowledgement are on. */
        public Voice(boolean speak, boolean pushToTalk, String voiceId, double speed, double volume,
                boolean subtitles) {
            this(speak, pushToTalk, voiceId, speed, volume, subtitles, false);
        }

        /** The settings as they were before the chime and the acknowledgement: both are on. */
        public Voice(boolean speak, boolean pushToTalk, String voiceId, double speed, double volume,
                boolean subtitles, boolean wakeWord) {
            this(speak, pushToTalk, voiceId, speed, volume, subtitles, wakeWord, true, true);
        }

        /** @return these settings with replies spoken or not */
        public Voice withSpeak(boolean next) {
            return new Voice(next, pushToTalk, voiceId, speed, volume, subtitles, wakeWord, chime, acknowledge);
        }

        /** @return these settings with push-to-talk on or off */
        public Voice withPushToTalk(boolean next) {
            return new Voice(speak, next, voiceId, speed, volume, subtitles, wakeWord, chime, acknowledge);
        }

        /** @return these settings with another voice */
        public Voice withVoiceId(String next) {
            return new Voice(speak, pushToTalk, next, speed, volume, subtitles, wakeWord, chime, acknowledge);
        }

        /** @return these settings with another speed */
        public Voice withSpeed(double next) {
            return new Voice(speak, pushToTalk, voiceId, next, volume, subtitles, wakeWord, chime, acknowledge);
        }

        /** @return these settings with another volume */
        public Voice withVolume(double next) {
            return new Voice(speak, pushToTalk, voiceId, speed, next, subtitles, wakeWord, chime, acknowledge);
        }

        /** @return these settings with captions on or off */
        public Voice withSubtitles(boolean next) {
            return new Voice(speak, pushToTalk, voiceId, speed, volume, next, wakeWord, chime, acknowledge);
        }

        /** @return these settings with the wake word on or off */
        public Voice withWakeWord(boolean next) {
            return new Voice(speak, pushToTalk, voiceId, speed, volume, subtitles, next, chime, acknowledge);
        }

        /** @return these settings with the activation chime on or off */
        public Voice withChime(boolean next) {
            return new Voice(speak, pushToTalk, voiceId, speed, volume, subtitles, wakeWord, next, acknowledge);
        }

        /** @return these settings with the spoken acknowledgement on or off */
        public Voice withAcknowledge(boolean next) {
            return new Voice(speak, pushToTalk, voiceId, speed, volume, subtitles, wakeWord, chime, next);
        }
    }

    public LumenSettings {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(cloud, "cloud");
        customUrl = Text.clean(customUrl);
        Objects.requireNonNull(local, "local");
        consented = consented.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(consented));
        Objects.requireNonNull(voice, "voice");
        Objects.requireNonNull(persona, "persona");
    }

    /**
     * @param provider a cloud provider
     * @return whether the player consented to it
     */
    public boolean consentedTo(CloudProvider provider) {
        return consented.contains(provider);
    }

    /** @return these settings with another mode */
    public LumenSettings withMode(Mode next) {
        return new LumenSettings(next, cloud, customUrl, local, consented, voice, persona, proactiveAlerts,
                keepHistory);
    }

    /** @return these settings with another cloud choice */
    public LumenSettings withCloud(Cloud next) {
        return new LumenSettings(mode, next, customUrl, local, consented, voice, persona, proactiveAlerts,
                keepHistory);
    }

    /**
     * @return these settings with another custom endpoint; consent to the custom endpoint was given to the old one, so
     *     a different address withdraws it and the player is asked again
     */
    public LumenSettings withCustomUrl(String next) {
        Set<CloudProvider> stillConsented = consented;
        if (!Text.clean(next).equals(customUrl) && consented.contains(CloudProvider.CUSTOM)) {
            EnumSet<CloudProvider> kept = EnumSet.copyOf(consented);
            kept.remove(CloudProvider.CUSTOM);
            stillConsented = kept;
        }
        return new LumenSettings(mode, cloud, next, local, stillConsented, voice, persona, proactiveAlerts,
                keepHistory);
    }

    /** @return these settings with another local choice */
    public LumenSettings withLocal(Local next) {
        return new LumenSettings(mode, cloud, customUrl, next, consented, voice, persona, proactiveAlerts,
                keepHistory);
    }

    /** @return these settings with consent given to, or withdrawn from, one provider */
    public LumenSettings withConsent(CloudProvider provider, boolean given) {
        Set<CloudProvider> next = consented.isEmpty() ? EnumSet.noneOf(CloudProvider.class) : EnumSet.copyOf(consented);
        if (given) {
            next.add(provider);
        } else {
            next.remove(provider);
        }
        return new LumenSettings(mode, cloud, customUrl, local, next, voice, persona, proactiveAlerts, keepHistory);
    }

    /** @return these settings with other voice settings */
    public LumenSettings withVoice(Voice next) {
        return new LumenSettings(mode, cloud, customUrl, local, consented, next, persona, proactiveAlerts,
                keepHistory);
    }

    /** @return these settings with another persona */
    public LumenSettings withPersona(Persona next) {
        return new LumenSettings(mode, cloud, customUrl, local, consented, voice, next, proactiveAlerts, keepHistory);
    }

    /** @return these settings with alerts on or off */
    public LumenSettings withProactiveAlerts(boolean next) {
        return new LumenSettings(mode, cloud, customUrl, local, consented, voice, persona, next, keepHistory);
    }

    /** @return these settings with history kept or not */
    public LumenSettings withKeepHistory(boolean next) {
        return new LumenSettings(mode, cloud, customUrl, local, consented, voice, persona, proactiveAlerts, next);
    }

    /**
     * Strips control characters and bounds the length. A class of its own, so the nested records' constructors can
     * use it without starting {@link LumenSettings}'s initialization: {@link Voice#DEFAULTS} is built while
     * {@link Voice} is initialized, and {@link LumenSettings#DEFAULTS} reads it, so a {@link Voice} touched first (the
     * voice runtime does, at game start) would otherwise see {@link LumenSettings} build its defaults from a null
     * voice and fail to initialize.
     */
    private static final class Text {

        private Text() {
        }

        static String clean(String text) {
            String cleaned = Objects.requireNonNull(text, "text").replaceAll("\\p{Cntrl}", "").strip();
            return cleaned.length() > MAX_TEXT_CHARS ? cleaned.substring(0, MAX_TEXT_CHARS) : cleaned;
        }
    }
}
