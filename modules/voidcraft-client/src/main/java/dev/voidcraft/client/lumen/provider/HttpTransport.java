package dev.voidcraft.client.lumen.provider;

import dev.voidcraft.client.lumen.CancelToken;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/** The one HTTP call a provider makes, behind a seam so every provider is tested without a network. */
public interface HttpTransport {

    /**
     * An answer.
     *
     * @param status the HTTP status
     * @param body the body, as UTF-8 text
     */
    record Response(int status, String body) {

        public Response {
            Objects.requireNonNull(body, "body");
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
