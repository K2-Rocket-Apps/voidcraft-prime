package dev.voidcraft.client.lumen.provider;

import dev.voidcraft.client.lumen.CancelToken;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** The one HTTP call a provider makes, behind a seam so every provider is tested without a network. */
public interface HttpTransport {

    /**
     * An answer.
     *
     * @param status the HTTP status
     * @param body the body, as UTF-8 text
     * @param retryAfter how long its {@code Retry-After} header asks a client to wait, when it gives a number of
     *     seconds
     */
    record Response(int status, String body, Optional<Duration> retryAfter) {

        public Response {
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(retryAfter, "retryAfter");
        }

        /**
         * An answer with no {@code Retry-After}.
         *
         * @param status the HTTP status
         * @param body the body
         */
        public Response(int status, String body) {
            this(status, body, Optional.empty());
        }
    }

    /**
     * POSTs a JSON body.
     *
     * @param uri where
     * @param headers request headers, which may hold a key: never logged
     * @param body the JSON body
     * @param timeout how long to wait for the whole answer
     * @param cancel aborts the request
     * @return the answer
     * @throws IOException when it cannot be reached, or timed out
     * @throws InterruptedException when cancelled or interrupted
     */
    Response post(URI uri, Map<String, String> headers, String body, Duration timeout, CancelToken cancel)
            throws IOException, InterruptedException;
}
