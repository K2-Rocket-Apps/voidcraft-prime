package dev.voidcraft.client.lumen.runtime;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * One short, fixed completion against a local {@code llama-server}, timed (ADR-0136 D10): what the settings screen
 * shows after a model is installed, so the player sees how quickly this machine reads and writes before relying on it.
 *
 * <p>The request asks for at most {@value #MAX_TOKENS} tokens at temperature 0 with Gemma 4's thinking turned off
 * ({@code chat_template_kwargs.enable_thinking=false}, verified against b11840), so the tokens timed are the answer's.
 * {@code llama-server} reports its own {@code timings} with each response: {@code prompt_per_second} is how fast it
 * read the prompt, {@code predicted_per_second} how fast it wrote. The wall time includes the HTTP exchange.
 */
public final class Benchmark {

    /** The most tokens the benchmark asks for. */
    public static final int MAX_TOKENS = 32;

    /** How much of a response is read. */
    static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private static final String SYSTEM = "You are a starship's computer. Answer in one short sentence.";
    private static final String USER = "Report the ship's status.";

    private Benchmark() {
    }

    /**
     * What the benchmark measured.
     *
     * @param wall the request's wall time
     * @param promptTokensPerSecond how fast the prompt was read, as {@code llama-server} timed it
     * @param predictedTokensPerSecond how fast the answer was written, as {@code llama-server} timed it
     * @param promptTokens the prompt's tokens
     * @param predictedTokens the answer's tokens
     */
    public record Result(Duration wall, OptionalDouble promptTokensPerSecond, OptionalDouble predictedTokensPerSecond,
            OptionalInt promptTokens, OptionalInt predictedTokens) {

        public Result {
            Objects.requireNonNull(wall, "wall");
            Objects.requireNonNull(promptTokensPerSecond, "promptTokensPerSecond");
            Objects.requireNonNull(predictedTokensPerSecond, "predictedTokensPerSecond");
            Objects.requireNonNull(promptTokens, "promptTokens");
            Objects.requireNonNull(predictedTokens, "predictedTokens");
        }

        /** @return one line for the settings screen */
        public String summary() {
            return String.format(Locale.ROOT,
                    "%d ms; prompt %s tokens/s (%s tokens), generation %s tokens/s (%s tokens)", wall.toMillis(),
                    rate(promptTokensPerSecond), count(promptTokens), rate(predictedTokensPerSecond),
                    count(predictedTokens));
        }

        private static String rate(OptionalDouble value) {
            return value.isPresent() ? String.format(Locale.ROOT, "%.1f", value.getAsDouble()) : "?";
        }

        private static String count(OptionalInt value) {
            return value.isPresent() ? Integer.toString(value.getAsInt()) : "?";
        }
    }

    /**
     * Runs the benchmark.
     *
     * @param http the transport
     * @param endpoint the API's base, as {@link LlamaServerSupervisor#endpoint()} gives it
     * @param timeout how long the completion may take
     * @param cancel checked before the request is sent
     * @return what was measured
     * @throws IOException when the server does not answer with a completion
     * @throws InterruptedException when interrupted while waiting
     */
    public static Result run(HttpTransport http, URI endpoint, Duration timeout, CancelToken cancel)
            throws IOException, InterruptedException {
        return run(http, endpoint, Optional.empty(), timeout, cancel);
    }

    /**
     * Runs the benchmark against a server that requires a key.
     *
     * @param http the transport
     * @param endpoint the API's base, as {@link LlamaServerSupervisor#endpoint()} gives it
     * @param apiKey the launch's key, as {@link LlamaServerSupervisor#apiKey()} gives it
     * @param timeout how long the completion may take
     * @param cancel checked before the request is sent
     * @return what was measured
     * @throws IOException when the server does not answer with a completion
     * @throws InterruptedException when interrupted while waiting
     */
    public static Result run(HttpTransport http, URI endpoint, Optional<String> apiKey, Duration timeout,
            CancelToken cancel) throws IOException, InterruptedException {
        cancel.check();
        URI completions = endpoint.resolve("chat/completions");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        apiKey.ifPresent(key -> headers.put("Authorization", "Bearer " + key));
        HttpTransport.Request request = new HttpTransport.Request("POST", completions, headers,
                Optional.of(requestBody()), timeout);
        long started = System.nanoTime();
        String body;
        int status;
        try (HttpTransport.Response response = http.send(request)) {
            status = response.status();
            InputStream in = response.body();
            byte[] bytes = in.readNBytes(MAX_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new IOException("the completion's response is larger than " + MAX_RESPONSE_BYTES + " bytes");
            }
            body = new String(bytes, StandardCharsets.UTF_8);
        }
        Duration wall = Duration.ofNanos(System.nanoTime() - started);
        if (status != 200) {
            throw new IOException("llama-server answered HTTP " + status + ": "
                    + body.substring(0, Math.min(body.length(), 300)));
        }
        return parse(body, wall);
    }

    /** @return the fixed request */
    static byte[] requestBody() {
        JsonValue.Obj request = JsonValue.object()
                .put("messages", JsonValue.array(List.of(
                        JsonValue.object().put("role", "system").put("content", SYSTEM).build(),
                        JsonValue.object().put("role", "user").put("content", USER).build())))
                .put("max_tokens", MAX_TOKENS)
                .put("temperature", 0L)
                .put("stream", false)
                .put("chat_template_kwargs", JsonValue.object().put("enable_thinking", false).build())
                .build();
        return request.toJson().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Reads {@code llama-server}'s response.
     *
     * @param body the response text
     * @param wall the request's wall time
     * @return what was measured
     * @throws IOException when the text is not a completion
     */
    static Result parse(String body, Duration wall) throws IOException {
        JsonValue.Obj response;
        try {
            response = JsonParser.parseObject(body, JsonParser.Limits.DOCUMENT);
        } catch (JsonParser.JsonFormatException malformed) {
            throw new IOException("llama-server's response is not JSON: " + malformed.getMessage());
        }
        if (response.get("choices").filter(JsonValue.Arr.class::isInstance).isEmpty()) {
            throw new IOException("llama-server's response has no choices");
        }
        Optional<JsonValue.Obj> timings = response.get("timings").filter(JsonValue.Obj.class::isInstance)
                .map(JsonValue.Obj.class::cast);
        OptionalDouble promptRate = timings.flatMap(t -> t.number("prompt_per_second"))
                .map(n -> OptionalDouble.of(n.doubleValue())).orElse(OptionalDouble.empty());
        OptionalDouble predictedRate = timings.flatMap(t -> t.number("predicted_per_second"))
                .map(n -> OptionalDouble.of(n.doubleValue())).orElse(OptionalDouble.empty());
        OptionalInt promptTokens = count(timings, "prompt_n");
        OptionalInt predictedTokens = count(timings, "predicted_n");
        return new Result(wall, promptRate, predictedRate, promptTokens, predictedTokens);
    }

    private static OptionalInt count(Optional<JsonValue.Obj> timings, String key) {
        Optional<BigDecimal> value = timings.flatMap(t -> t.number(key));
        if (value.isEmpty()) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(value.get().intValueExact());
        } catch (ArithmeticException notAnInteger) {
            return OptionalInt.empty();
        }
    }
}
