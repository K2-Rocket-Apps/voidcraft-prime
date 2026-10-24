package dev.voidcraft.client.lumen.provider;

import dev.voidcraft.client.lumen.CancelToken;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * {@link HttpTransport} over the JDK's own client: no redirects (a provider endpoint never needs one, and following one
 * could carry a key somewhere else), a connect timeout, and a body cap so a misbehaving endpoint cannot fill the
 * game's memory.
 */
public final class JdkHttpTransport implements HttpTransport {

    /** The largest answer read. */
    public static final int MAX_BODY_BYTES = 2 * 1024 * 1024;

    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Override
    public Response post(URI uri, Map<String, String> headers, String body, Duration timeout, CancelToken cancel)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(timeout)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .header("Content-Type", "application/json");
        headers.forEach(request::header);
        CompletableFuture<HttpResponse<InputStream>> sent = client.sendAsync(request.build(),
                HttpResponse.BodyHandlers.ofInputStream());
        cancel.onCancel(() -> sent.cancel(true));
        HttpResponse<InputStream> response;
        try {
            response = sent.get();
        } catch (CancellationException cancelled) {
            throw new InterruptedException("cancelled");
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            throw new IOException(cause == null ? "request failed" : cause.getClass().getSimpleName());
        }
        try (InputStream in = response.body()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                if (cancel.cancelled()) {
                    throw new InterruptedException("cancelled");
                }
                if (out.size() + read > MAX_BODY_BYTES) {
                    throw new IOException("answer larger than " + MAX_BODY_BYTES + " bytes");
                }
                out.write(buffer, 0, read);
            }
            return new Response(response.statusCode(), out.toString(StandardCharsets.UTF_8),
                    response.headers().firstValue("Retry-After").flatMap(JdkHttpTransport::seconds));
        }
    }

    /** {@code Retry-After} as a whole number of seconds; its HTTP-date form is not used by these providers. */
    static Optional<Duration> seconds(String value) {
        String digits = value.strip();
        if (digits.isEmpty() || digits.length() > 6 || !digits.chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        return Optional.of(Duration.ofSeconds(Long.parseLong(digits)));
    }
}
