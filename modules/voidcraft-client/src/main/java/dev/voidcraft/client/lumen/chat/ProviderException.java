package dev.voidcraft.client.lumen.chat;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Why a model could not answer, in terms the player can act on. Its message never holds an API key, a request body or a
 * header: a provider's error text is reduced to its HTTP status and its own short error message before it gets here.
 */
public final class ProviderException extends Exception {

    private static final long serialVersionUID = 1L;

    /** What went wrong. */
    public enum Kind {
        /** No key, or the key was refused. */
        AUTH,
        /** The provider is rate limiting or out of quota. */
        RATE_LIMITED,
        /** It could not be reached, or timed out. */
        NETWORK,
        /** It answered with something that is not a chat completion. */
        BAD_RESPONSE,
        /** It refused the request itself (a 4xx other than auth and rate limits). */
        REFUSED,
        /** It failed on its side (a 5xx). */
        SERVER,
        /** The player has not consented to sending their conversation to this cloud provider. */
        CONSENT_REQUIRED,
        /** The player cancelled. */
        CANCELLED
    }

    private final Kind kind;
    private final transient Optional<Duration> retryAfter;

    /**
     * @param kind what went wrong
     * @param message a short description holding no secret
     */
    public ProviderException(Kind kind, String message) {
        this(kind, message, Optional.empty());
    }

    /**
     * @param kind what went wrong
     * @param message a short description holding no secret
     * @param retryAfter how long the provider asked to be left before it is asked again, when it said
     */
    public ProviderException(Kind kind, String message, Optional<Duration> retryAfter) {
        super(Objects.requireNonNull(message, "message"));
        this.kind = Objects.requireNonNull(kind, "kind");
        this.retryAfter = Objects.requireNonNull(retryAfter, "retryAfter");
    }

    /** @return what went wrong */
    public Kind kind() {
        return kind;
    }

    /** @return how long the provider asked to be left before it is asked again, when it said */
    public Optional<Duration> retryAfter() {
        return retryAfter;
    }
}
