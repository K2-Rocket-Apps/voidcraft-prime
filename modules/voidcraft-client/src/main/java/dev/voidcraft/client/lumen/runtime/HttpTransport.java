package dev.voidcraft.client.lumen.runtime;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The ship computer's one HTTP seam on the player's machine: downloads, {@code llama-server}'s health check and the
 * benchmark. Tests answer it with a fake or a loopback server; {@link #system()} is {@link HttpClient}.
 *
 * <p>A transport never follows a redirect itself. The {@link Downloader} follows them by hand, so every hop's host is
 * checked against its allowlist before a byte is requested from it.
 */
public interface HttpTransport {

    /**
     * One request.
     *
     * @param method {@code GET}, {@code HEAD} or {@code POST}
     * @param uri where to
     * @param headers request headers
     * @param body the request body, for a {@code POST}
     * @param timeout how long to wait for the response's headers
     */
    record Request(String method, URI uri, Map<String, String> headers, Optional<byte[]> body, Duration timeout) {

        public Request {
            Objects.requireNonNull(method, "method");
            Objects.requireNonNull(uri, "uri");
            headers = Map.copyOf(headers);
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(timeout, "timeout");
        }

        /**
         * @param uri where to
         * @param timeout how long to wait for the headers
         * @return a {@code GET} with no headers
         */
        public static Request get(URI uri, Duration timeout) {
            return new Request("GET", uri, Map.of(), Optional.empty(), timeout);
        }
    }

    /** A response whose body is read as a stream; closing it releases the connection. */
    interface Response extends Closeable {

        /** @return the status code */
        int status();

        /**
         * @param name a header name, any case
         * @return its first value
         */
        Optional<String> header(String name);

        /** @return the body, read once */
        InputStream body();
    }

    /**
     * Sends a request and returns once its headers have arrived.
     *
     * @param request the request
     * @return the response, which the caller closes
     * @throws IOException when the exchange fails
     * @throws InterruptedException when interrupted while waiting
     */
    Response send(Request request) throws IOException, InterruptedException;

    /**
     * {@link HttpClient} with redirects off and HTTP/1.1, the one protocol {@code llama-server} speaks; it uses the
     * JVM's default proxy selector, as every other connection the game makes does.
     *
     * @return a transport
     */
    static HttpTransport system() {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
        return request -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder(request.uri()).timeout(request.timeout());
            request.headers().forEach(builder::header);
            HttpRequest.BodyPublisher publisher = request.body().map(HttpRequest.BodyPublishers::ofByteArray)
                    .orElseGet(HttpRequest.BodyPublishers::noBody);
            builder.method(request.method(), publisher);
            HttpResponse<InputStream> response = client.send(builder.build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            return new Response() {
                @Override
                public int status() {
                    return response.statusCode();
                }

                @Override
                public Optional<String> header(String name) {
                    return response.headers().firstValue(name);
                }

                @Override
                public InputStream body() {
                    return response.body();
                }

                @Override
                public void close() throws IOException {
                    response.body().close();
                }
            };
        };
    }
}
