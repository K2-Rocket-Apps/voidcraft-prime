package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0136 D10: the JDK transport against a loopback server, the only network a unit test may use. */
class HttpTransportTest {

    private HttpServer server;
    private URI base;
    private final AtomicReference<String> posted = new AtomicReference<>();

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hello", exchange -> {
            byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("X-Lumen", "yes");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/hello");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/echo", exchange -> {
            posted.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
                    + "|" + exchange.getRequestHeaders().getFirst("Content-Type"));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    @AfterEach
    void close() {
        server.stop(0);
    }

    @Test
    @DisplayName("a GET returns the status, headers and a streamed body")
    void get() throws Exception {
        try (HttpTransport.Response response = HttpTransport.system().send(
                HttpTransport.Request.get(base.resolve("hello"), Duration.ofSeconds(5)))) {
            assertEquals(200, response.status());
            assertEquals(Optional.of("yes"), response.header("x-lumen"));
            assertEquals("hello", new String(response.body().readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("a redirect is returned, not followed: the downloader checks each hop itself")
    void redirectsAreNotFollowed() throws Exception {
        try (HttpTransport.Response response = HttpTransport.system().send(
                HttpTransport.Request.get(base.resolve("moved"), Duration.ofSeconds(5)))) {
            assertEquals(302, response.status());
            assertEquals(Optional.of("/hello"), response.header("Location"));
        }
    }

    @Test
    @DisplayName("a POST carries its body and headers")
    void post() throws Exception {
        HttpTransport.Request request = new HttpTransport.Request("POST", base.resolve("echo"),
                Map.of("Content-Type", "application/json"), Optional.of("{\"a\":1}".getBytes(StandardCharsets.UTF_8)),
                Duration.ofSeconds(5));
        try (HttpTransport.Response response = HttpTransport.system().send(request)) {
            assertEquals(204, response.status());
        }
        assertEquals("{\"a\":1}|application/json", posted.get());
    }
}
