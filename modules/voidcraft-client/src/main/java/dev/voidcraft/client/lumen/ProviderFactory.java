package dev.voidcraft.client.lumen;

import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.provider.AnthropicProvider;
import dev.voidcraft.client.lumen.provider.Endpoint;
import dev.voidcraft.client.lumen.provider.HttpTransport;
import dev.voidcraft.client.lumen.provider.OpenAiCompatibleProvider;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.net.URI;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Turns a player's settings into the model Lumen asks (ADR-0136 D10), or the reason there is none yet: the typed
 * console needs no model, a cloud provider needs the player's consent and key, and the local model needs its runtime
 * running.
 */
public final class ProviderFactory {

    /**
     * A model, or why there is none.
     *
     * @param provider the model
     * @param problem what the player must do first, when there is no model
     */
    public record Choice(Optional<ChatProvider> provider, Optional<String> problem) {

        public Choice {
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(problem, "problem");
        }

        static Choice of(ChatProvider provider) {
            return new Choice(Optional.of(provider), Optional.empty());
        }

        static Choice none(String problem) {
            return new Choice(Optional.empty(), Optional.of(problem));
        }
    }

    private final HttpTransport transport;
    private final Function<String, Optional<String>> keys;
    private final Supplier<Optional<URI>> localEndpoint;
    private final Supplier<Optional<String>> localKey;

    /**
     * @param transport the HTTP seam
     * @param keys an account's API key, from the credential store, read at each request
     * @param localEndpoint the local runtime's base address while it runs
     */
    public ProviderFactory(HttpTransport transport, Function<String, Optional<String>> keys,
            Supplier<Optional<URI>> localEndpoint) {
        this(transport, keys, localEndpoint, Optional::empty);
    }

    /**
     * @param transport the HTTP seam
     * @param keys an account's API key, from the credential store, read at each request
     * @param localEndpoint the local runtime's base address while it runs
     * @param localKey the key the local runtime's current launch requires
     */
    public ProviderFactory(HttpTransport transport, Function<String, Optional<String>> keys,
            Supplier<Optional<URI>> localEndpoint, Supplier<Optional<String>> localKey) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.keys = Objects.requireNonNull(keys, "keys");
        this.localEndpoint = Objects.requireNonNull(localEndpoint, "localEndpoint");
        this.localKey = Objects.requireNonNull(localKey, "localKey");
    }

    /**
     * @param settings the player's settings
     * @return the model, or what the player must do first
     */
    public Choice choose(LumenSettings settings) {
        return choose(settings, () -> settings);
    }

    /**
     * Chooses the model on the game's thread without touching the credential store: the key is read on the agent's
     * thread at each request, where a keyring's unlock prompt cannot freeze the game, and a missing key is answered
     * there.
     *
     * @param settings the player's settings now
     * @param live the player's settings as they change: consent withdrawn while a turn runs stops its next request
     * @return the model, or what the player must do first
     */
    public Choice choose(LumenSettings settings, Supplier<LumenSettings> live) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(live, "live");
        switch (settings.mode()) {
            case CONSOLE_ONLY:
                return Choice.none("No AI model is set up, so Lumen answers typed tool commands only. Type help, or"
                        + " choose a local or cloud model in Lumen's settings.");
            case LOCAL:
                Optional<URI> local = localEndpoint.get();
                if (local.isEmpty()) {
                    return Choice.none("The local model is not running. Start it in Lumen's settings (Local).");
                }
                return Choice.of(new OpenAiCompatibleProvider(Endpoint.local(local.get(), settings.local().model(),
                        settings.local().thinking()), transport, localKey, () -> true));
            case CLOUD:
            default:
                return cloud(settings, live);
        }
    }

    private Choice cloud(LumenSettings settings, Supplier<LumenSettings> live) {
        LumenSettings.CloudProvider provider = settings.cloud().provider();
        if (!settings.consentedTo(provider)) {
            return Choice.none("Lumen has not been allowed to send conversations to "
                    + name(provider) + ". Review and accept the consent in Lumen's settings (Cloud).");
        }
        Endpoint endpoint;
        try {
            endpoint = switch (provider) {
                case GEMINI -> Endpoint.gemini(settings.cloud().model());
                case OPENROUTER -> Endpoint.openRouter(settings.cloud().model());
                case ANTHROPIC -> Endpoint.anthropic(settings.cloud().model());
                case MISTRAL -> Endpoint.mistral(settings.cloud().model());
                case CUSTOM -> Endpoint.custom(URI.create(settings.customUrl()), settings.cloud().model());
            };
        } catch (IllegalArgumentException wrong) {
            return Choice.none("The " + name(provider) + " settings are not usable: " + wrong.getMessage());
        }
        String account = endpoint.kind().account();
        String customUrl = settings.customUrl();
        Supplier<Optional<String>> key = () -> keys.apply(account);
        BooleanSupplier consented = () -> {
            LumenSettings now = live.get();
            return now.consentedTo(provider) && now.cloud().provider() == provider
                    && (provider != LumenSettings.CloudProvider.CUSTOM || now.customUrl().equals(customUrl));
        };
        if (endpoint.kind() == Endpoint.Kind.ANTHROPIC) {
            return Choice.of(new AnthropicProvider(endpoint, transport, key, consented));
        }
        return Choice.of(new OpenAiCompatibleProvider(endpoint, transport, key, consented));
    }

    private static String name(LumenSettings.CloudProvider provider) {
        return switch (provider) {
            case GEMINI -> "Gemini";
            case OPENROUTER -> "OpenRouter";
            case ANTHROPIC -> "Claude";
            case MISTRAL -> "Mistral";
            case CUSTOM -> "your endpoint";
        };
    }
}
