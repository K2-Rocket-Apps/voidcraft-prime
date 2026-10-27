package dev.voidcraft.client.lumen.provider;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Where a chat request is sent, and how (ADR-0136 D10). Each kind says what it needs: the player's own
 * {@code llama-server} on loopback, Gemini's OpenAI-compatible endpoint, OpenRouter, Mistral, an endpoint the player
 * names (which must be HTTPS unless it is on their own machine), or Anthropic's Messages API for Claude.
 *
 * @param kind which provider
 * @param chatCompletions the full {@code .../chat/completions} URI, or for {@link Kind#ANTHROPIC} the {@code
 *     /v1/messages} URI
 * @param model the model id the provider knows
 * @param reasoningEffort what to ask a reasoning model for ({@code reasoning_effort}), when the provider takes it
 * @param thinking for {@code llama-server}: whether the chat template may think before answering; off answers a tool
 *     call several times faster on a CPU (1.4 s against 5.1 s for Gemma 4 E2B, measured 2026-10-24)
 * @param timeout how long one answer may take
 */
public record Endpoint(Kind kind, URI chatCompletions, String model, Optional<String> reasoningEffort, boolean thinking,
        Duration timeout) {

    /** Gemini's OpenAI-compatible chat endpoint. */
    public static final URI GEMINI = URI.create(
            "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions");

    /** OpenRouter's chat endpoint. */
    public static final URI OPENROUTER = URI.create("https://openrouter.ai/api/v1/chat/completions");

    /** Mistral's chat endpoint. */
    public static final URI MISTRAL = URI.create("https://api.mistral.ai/v1/chat/completions");

    /** Anthropic's Messages API. */
    public static final URI ANTHROPIC = URI.create("https://api.anthropic.com/v1/messages");

    /** The longest model id accepted. */
    public static final int MAX_MODEL_CHARS = 128;

    /** Which provider. */
    public enum Kind {
        /** The player's own {@code llama-server}, outside the game. */
        LOCAL,
        /** Google's Gemini API. */
        GEMINI,
        /** OpenRouter. */
        OPENROUTER,
        /** Anthropic's Claude, through the native Messages API. */
        ANTHROPIC,
        /** Mistral AI. */
        MISTRAL,
        /** An OpenAI-compatible endpoint the player names. */
        CUSTOM;

        /** @return the account its key is stored under, such as {@code gemini} */
        public String account() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public Endpoint {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(chatCompletions, "chatCompletions");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(reasoningEffort, "reasoningEffort");
        Objects.requireNonNull(timeout, "timeout");
        if (model.isBlank() || model.length() > MAX_MODEL_CHARS) {
            throw new IllegalArgumentException("a model id is 1 to " + MAX_MODEL_CHARS + " characters");
        }
        if (!"https".equalsIgnoreCase(chatCompletions.getScheme()) && !loopback(chatCompletions)) {
            throw new IllegalArgumentException("an endpoint off this machine must use https");
        }
        if (chatCompletions.getUserInfo() != null) {
            throw new IllegalArgumentException("an endpoint must not carry credentials in its address");
        }
    }

    /**
     * @param model a Gemini model id, such as {@code gemini-3.5-flash}
     * @return the Gemini endpoint
     */
    public static Endpoint gemini(String model) {
        // Only Gemini's own thinking models take a reasoning effort; the Gemma models it also hosts do not.
        Optional<String> effort = model.startsWith("gemini") ? Optional.of("low") : Optional.empty();
        return new Endpoint(Kind.GEMINI, GEMINI, model, effort, false, Duration.ofSeconds(60));
    }

    /**
     * @param model an OpenRouter model id, such as {@code google/gemma-4-26b-a4b-it}
     * @return the OpenRouter endpoint
     */
    public static Endpoint openRouter(String model) {
        return new Endpoint(Kind.OPENROUTER, OPENROUTER, model, Optional.empty(), false, Duration.ofSeconds(60));
    }

    /**
     * @param model a Mistral model id, such as {@code mistral-large-latest}
     * @return the Mistral endpoint
     */
    public static Endpoint mistral(String model) {
        return new Endpoint(Kind.MISTRAL, MISTRAL, model, Optional.empty(), false, Duration.ofSeconds(60));
    }

    /**
     * @param model a Claude model id, such as {@code claude-sonnet-5-5}
     * @return the Anthropic endpoint
     */
    public static Endpoint anthropic(String model) {
        // Thinking cannot be switched off on the Claude 5 models, so the ship computer asks for the least of it: one
        // short decision per step. Older models take no effort and think only when asked to, so they are sent none.
        Optional<String> effort = model.matches("claude-(fable|mythos|opus|sonnet|haiku)-5(-[0-9]+)?")
                ? Optional.of("low") : Optional.empty();
        return new Endpoint(Kind.ANTHROPIC, ANTHROPIC, model, effort, false, Duration.ofSeconds(90));
    }

    /**
     * @param base the {@code llama-server} base, such as {@code http://127.0.0.1:41234}
     * @param model the model's name, for the log only ({@code llama-server} serves one model)
     * @param thinking whether the template may think first
     * @return the local endpoint
     */
    public static Endpoint local(URI base, String model, boolean thinking) {
        URI uri = base.resolve("/v1/chat/completions");
        if (!loopback(uri)) {
            throw new IllegalArgumentException("the local runtime must be on this machine");
        }
        return new Endpoint(Kind.LOCAL, uri, model, Optional.empty(), thinking, Duration.ofSeconds(180));
    }

    /**
     * @param chatCompletions the player's endpoint
     * @param model its model id
     * @return the custom endpoint
     */
    public static Endpoint custom(URI chatCompletions, String model) {
        return new Endpoint(Kind.CUSTOM, chatCompletions, model, Optional.empty(), false, Duration.ofSeconds(90));
    }

    /** @return whether a request leaves the player's machine */
    public boolean cloud() {
        return !loopback(chatCompletions);
    }

    private static boolean loopback(URI uri) {
        String host = uri.getHost();
        if (host == null) {
            return false;
        }
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }
        // Only a literal address is resolved; a name other than localhost is never looked up here.
        if (!host.matches("[0-9.]+") && !host.contains(":") && !host.startsWith("[")) {
            return false;
        }
        try {
            return InetAddress.getByName(host).isLoopbackAddress();
        } catch (UnknownHostException notAnAddress) {
            return false;
        }
    }
}
