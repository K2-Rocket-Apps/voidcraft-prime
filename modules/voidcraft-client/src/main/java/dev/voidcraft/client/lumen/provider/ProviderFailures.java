package dev.voidcraft.client.lumen.provider;

import dev.voidcraft.client.lumen.chat.ProviderException;
import java.time.Duration;
import java.util.Optional;

/** Turns a non-200 answer into the {@link ProviderException} every cloud provider reports the same way. */
final class ProviderFailures {

    private ProviderFailures() {
    }

    /**
     * @param who what the player is told they were talking to
     * @param response the provider's answer
     * @return the failure, holding the status and the provider's own short message, never the request or the key
     */
    static ProviderException of(String who, HttpTransport.Response response) {
        int status = response.status();
        String said = OpenAiCompatibleProvider.providerMessage(response.body());
        ProviderException.Kind kind;
        if (status == 401 || status == 403) {
            kind = ProviderException.Kind.AUTH;
        } else if (status == 429) {
            kind = ProviderException.Kind.RATE_LIMITED;
        } else if (status >= 500) {
            kind = ProviderException.Kind.SERVER;
        } else {
            kind = ProviderException.Kind.REFUSED;
        }
        Optional<Duration> retryAfter = status == 429 || status >= 500
                ? response.retryAfter().or(() -> OpenAiCompatibleProvider.retryDelay(response.body()))
                : Optional.empty();
        // The wait goes before the provider's own words, which are cut short and open with boilerplate.
        String message = who + " answered HTTP " + status
                + retryAfter.map(wait -> " (try again in " + OpenAiCompatibleProvider.spoken(wait) + ")").orElse("")
                + (said.isEmpty() ? "." : ": " + said);
        return new ProviderException(kind, message, retryAfter);
    }
}
