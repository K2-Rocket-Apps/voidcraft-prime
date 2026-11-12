package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0136 D10: one fixed, short completion, timed by llama-server's own timings and by the wall clock. */
class BenchmarkTest {

    /**
     * The response llama-server b11840 gave Gemma 4 E2B (Q4_0, {@code -t 2 -c 8192}) on 2026-10-24 for a 32-token,
     * thinking-off request, verbatim but for the model's path, shortened to its file name.
     */
    private static final String RESPONSE = "{\"choices\":[{\"finish_reason\":\"stop\",\"index\":0,\"message\":"
            + "{\"role\":\"assistant\",\"content\":\"The project is currently on track.\"}}],\"created\":1792831820,"
            + "\"model\":\"gemma-4-E2B-it-Q4_0.gguf\",\"system_fingerprint\":\"b11840-36e36e63a\","
            + "\"object\":\"chat.completion\",\"usage\":{\"completion_tokens\":8,\"prompt_tokens\":18,"
            + "\"total_tokens\":26,\"prompt_tokens_details\":{\"cached_tokens\":0}},"
            + "\"id\":\"chatcmpl-uvBPkRgi9Pv8GnI3wgHRmF5N4yduGehy\",\"timings\":{\"cache_n\":0,\"prompt_n\":18,"
            + "\"prompt_ms\":311.3,\"prompt_per_token_ms\":17.294444444444444,\"prompt_per_second\":57.822036620623194,"
            + "\"predicted_n\":8,\"predicted_ms\":426.366,\"predicted_per_token_ms\":60.90942857142857,"
            + "\"predicted_per_second\":16.41781943213108}}";

    private HttpServer server;
    private URI endpoint;
    private final AtomicReference<String> request = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> response = new AtomicReference<>(RESPONSE);

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = response.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/");
    }

    @AfterEach
    void close() {
        server.stop(0);
    }

    @Test
    @DisplayName("the request asks for 32 tokens at temperature 0 with thinking off, and the timings are read")
    void measures() throws Exception {
        Benchmark.Result result = Benchmark.run(HttpTransport.system(), endpoint, Duration.ofSeconds(10),
                CancelToken.NONE);
        JsonValue.Obj sent = JsonParser.parseObject(request.get(), JsonParser.Limits.DOCUMENT);
        assertEquals(32, sent.number("max_tokens").orElseThrow().intValueExact());
        assertEquals(0, sent.number("temperature").orElseThrow().intValueExact());
        assertEquals(false, sent.bool("stream").orElseThrow());
        assertEquals(false, ((JsonValue.Obj) sent.get("chat_template_kwargs").orElseThrow()).bool("enable_thinking")
                .orElseThrow());
        assertEquals(2, ((JsonValue.Arr) sent.get("messages").orElseThrow()).values().size());
        assertEquals(57.822036620623194, result.promptTokensPerSecond().getAsDouble(), 1e-9);
        assertEquals(16.41781943213108, result.predictedTokensPerSecond().getAsDouble(), 1e-9);
        assertEquals(OptionalInt.of(18), result.promptTokens());
        assertEquals(OptionalInt.of(8), result.predictedTokens());
        assertTrue(result.wall().toNanos() > 0);
        assertTrue(result.summary().contains("generation 16.4 tokens/s (8 tokens)"), result.summary());
    }

    @Test
    @DisplayName("a server without timings still gives a wall time; an error status or a non-completion fails")
    void partialAndFailures() throws Exception {
        response.set("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"}}]}");
        Benchmark.Result bare = Benchmark.run(HttpTransport.system(), endpoint, Duration.ofSeconds(10),
                CancelToken.NONE);
        assertEquals(OptionalDouble.empty(), bare.predictedTokensPerSecond());
        assertTrue(bare.summary().contains("generation ? tokens/s"), bare.summary());

        status.set(503);
        response.set("{\"error\":{\"code\":503,\"message\":\"Loading model\"}}");
        IOException loading = assertThrows(IOException.class, () -> Benchmark.run(HttpTransport.system(), endpoint,
                Duration.ofSeconds(10), CancelToken.NONE));
        assertTrue(loading.getMessage().contains("503"), loading.getMessage());

        status.set(200);
        response.set("{\"error\":\"no\"}");
        assertThrows(IOException.class, () -> Benchmark.run(HttpTransport.system(), endpoint, Duration.ofSeconds(10),
                CancelToken.NONE));
        response.set("not json");
        assertThrows(IOException.class, () -> Benchmark.run(HttpTransport.system(), endpoint, Duration.ofSeconds(10),
                CancelToken.NONE));
    }

    @Test
    @DisplayName("a cancelled token sends nothing")
    void cancelledSendsNothing() {
        CancelToken cancel = new CancelToken();
        cancel.cancel();
        assertThrows(CancelToken.CancelledException.class, () -> Benchmark.run(HttpTransport.system(), endpoint,
                Duration.ofSeconds(10), cancel));
        assertEquals(null, request.get());
    }
}
