package dev.voidcraft.client.lumen.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.client.lumen.chat.ToolCall;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The OpenAI-compatible provider's wire format, error mapping, consent and key handling (ADR-0136 D10). */
class OpenAiCompatibleProviderTest {

    private static final String KEY = "AQ.test-secret-key-0123456789";

    private final List<String> bodies = new ArrayList<>();
    private final List<Map<String, String>> headers = new ArrayList<>();

    private HttpTransport answering(int status, String body) {
        return (uri, sentHeaders, sentBody, timeout, cancel) -> {
            headers.add(sentHeaders);
            bodies.add(sentBody);
            return new HttpTransport.Response(status, body);
        };
    }

    private OpenAiCompatibleProvider gemini(HttpTransport transport, boolean consented) {
        return new OpenAiCompatibleProvider(Endpoint.gemini("gemini-2.5-flash"), transport, () -> Optional.of(KEY),
                () -> consented);
    }

    private static ChatProvider.Request request(List<ChatMessage> messages) {
        return new ChatProvider.Request(messages, List.of(new ChatProvider.ToolSpec("helm_status", "Reads the Helm.",
                JsonValue.object().put("type", "object").build())), 200);
    }

    @Test
    @DisplayName("a tool call is parsed, and echoed back verbatim with Gemini's thought signature")
    void toolCallRoundTrip() throws Exception {
        String answer = "{\"choices\":[{\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\","
                + "\"content\":null,\"reasoning_content\":\"secret chain of thought\",\"tool_calls\":[{\"id\":\"c1\","
                + "\"type\":\"function\",\"function\":{\"name\":\"helm_status\",\"arguments\":\"{}\"},"
                + "\"extra_content\":{\"google\":{\"thought_signature\":\"SIG==\"}}}]}}],"
                + "\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":9}}";
        OpenAiCompatibleProvider provider = gemini(answering(200, answer), true);
        ChatProvider.Reply reply = provider.complete(request(List.of(new ChatMessage.System("be brief"),
                new ChatMessage.User("status?"))), CancelToken.NONE);
        assertEquals("", reply.message().text(), "the reasoning trace is not kept as words");
        assertEquals(1, reply.message().toolCalls().size());
        ToolCall call = reply.message().toolCalls().get(0);
        assertEquals("c1", call.id());
        assertEquals("helm_status", call.name());
        assertEquals(120, reply.promptTokens());

        provider.complete(request(List.of(new ChatMessage.User("status?"), reply.message(),
                new ChatMessage.ToolResult("c1", "helm_status", "{\"status\":\"OK\"}"))), CancelToken.NONE);
        String second = bodies.get(1);
        assertTrue(second.contains("\"thought_signature\":\"SIG==\""), "the signature goes back verbatim");
        assertFalse(second.contains("secret chain of thought"), "reasoning is never sent back");
        JsonValue.Obj body = JsonParser.parseObject(second, OpenAiCompatibleProvider.ANSWER);
        JsonValue.Arr messages = (JsonValue.Arr) body.get("messages").orElseThrow();
        JsonValue.Obj assistant = (JsonValue.Obj) messages.values().get(1);
        assertEquals(JsonValue.NULL, assistant.get("content").orElseThrow());
        JsonValue.Obj tool = (JsonValue.Obj) messages.values().get(2);
        assertEquals("tool", tool.string("role").orElseThrow());
        assertEquals("c1", tool.string("tool_call_id").orElseThrow());
        assertEquals("Bearer " + KEY, headers.get(0).get("Authorization"));
        assertEquals("low", body.string("reasoning_effort").orElseThrow());
        assertEquals("auto", body.string("tool_choice").orElseThrow());
        ChatProvider.Request asked = request(List.of(new ChatMessage.User("follow the drone")));
        String must = provider.body(new ChatProvider.Request(asked.messages(), asked.tools(), asked.maxTokens(), true));
        assertEquals("required", JsonParser.parseObject(must, OpenAiCompatibleProvider.ANSWER).string("tool_choice")
                .orElseThrow(), "a round that must act says so");
    }

    @Test
    @DisplayName("arguments as an object, a missing id, and content as text parts are all read")
    void tolerantParsing() throws Exception {
        String answer = "{\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Aye. \"},"
                + "{\"type\":\"text\",\"text\":\"Done.\"}],\"tool_calls\":[{\"type\":\"function\",\"function\":{"
                + "\"name\":\"helm_set_throttle\",\"arguments\":{\"percent\":40}}}]}}]}";
        ChatProvider.Reply reply = gemini(answering(200, answer), true).complete(request(List.of(
                new ChatMessage.User("go"))), CancelToken.NONE);
        assertEquals("Aye. Done.", reply.message().text());
        ToolCall call = reply.message().toolCalls().get(0);
        assertEquals("call_1", call.id());
        assertEquals("{\"percent\":40}", call.arguments());
        assertEquals("call_1", call.raw().orElseThrow().string("id").orElseThrow(), "the echoed call carries the id");
    }

    @Test
    @DisplayName("HTTP failures map to kinds the player can act on, and never carry the key")
    void failures() {
        assertEquals(ProviderException.Kind.AUTH, failure(401, "{\"error\":{\"message\":\"API key not valid.\"}}"));
        assertEquals(ProviderException.Kind.RATE_LIMITED, failure(429, "{}"));
        assertEquals(ProviderException.Kind.SERVER, failure(503, "oops"));
        ProviderException refused = assertThrows(ProviderException.class, () -> gemini(answering(400,
                "[{\"error\":{\"code\":400,\"message\":\"Function call is missing a thought_signature.\"}}]"), true)
                .complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(ProviderException.Kind.REFUSED, refused.kind());
        assertTrue(refused.getMessage().contains("thought_signature"), refused.getMessage());
        assertFalse(refused.getMessage().contains(KEY));
        ProviderException bad = assertThrows(ProviderException.class, () -> gemini(answering(200, "<html>"), true)
                .complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(ProviderException.Kind.BAD_RESPONSE, bad.kind());
        ProviderException offline = assertThrows(ProviderException.class, () -> gemini(
                (uri, h, b, t, c) -> {
                    throw new IOException("Connection refused to secret host " + KEY);
                }, true).complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(ProviderException.Kind.NETWORK, offline.kind());
        assertFalse(offline.getMessage().contains(KEY), "an exception's own text is never passed on");
    }

    @Test
    @DisplayName("a rate limit says how long it lasts: Gemini's RetryInfo, or a Retry-After header in seconds")
    void retryAfter() {
        // The shape of Gemini's answer to a spent free-tier daily limit, as received on 2026-10-24.
        String daily = "[{\"error\":{\"code\":429,\"message\":\"You exceeded your current quota, please check"
                + " your plan and billing details.\",\"status\":\"RESOURCE_EXHAUSTED\",\"details\":["
                + "{\"@type\":\"type.googleapis.com/google.rpc.Help\",\"links\":[]},"
                + "{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\",\"retryDelay\":\"76094s\"}]}}]";
        ProviderException spent = assertThrows(ProviderException.class, () -> gemini(answering(429, daily), true)
                .complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(Optional.of(Duration.ofSeconds(76_094)), spent.retryAfter());
        assertTrue(spent.getMessage().contains("(try again in 21 h 9 min)"), spent.getMessage());

        assertEquals(Optional.of(Duration.ofMillis(41_500)), OpenAiCompatibleProvider.retryDelay(
                "{\"error\":{\"details\":[{\"retryDelay\":\"41.5s\"}]}}"));
        assertEquals(Optional.empty(), OpenAiCompatibleProvider.retryDelay("{\"error\":{\"details\":"
                + "[{\"retryDelay\":\"soon\"}]}}"));
        assertEquals(Optional.empty(), OpenAiCompatibleProvider.retryDelay("<html>"));

        ProviderException header = assertThrows(ProviderException.class, () -> gemini(
                (uri, h, b, t, c) -> new HttpTransport.Response(429, "{}", Optional.of(Duration.ofSeconds(12))),
                true).complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(Optional.of(Duration.ofSeconds(12)), header.retryAfter());
        assertEquals(Optional.of(Duration.ofSeconds(30)), JdkHttpTransport.seconds(" 30 "));
        assertEquals(Optional.empty(), JdkHttpTransport.seconds("Wed, 21 Oct 2026 07:28:00 GMT"));

        ProviderException refused = assertThrows(ProviderException.class, () -> gemini(answering(400, daily), true)
                .complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(Optional.empty(), refused.retryAfter(), "only a rate limit or a server error is waited out");
        assertEquals("41 s", OpenAiCompatibleProvider.spoken(Duration.ofSeconds(41)));
        assertEquals("3 min", OpenAiCompatibleProvider.spoken(Duration.ofSeconds(170)));
        assertEquals("2 h", OpenAiCompatibleProvider.spoken(Duration.ofHours(2)));
    }

    private ProviderException.Kind failure(int status, String body) {
        return assertThrows(ProviderException.class, () -> gemini(answering(status, body), true)
                .complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE)).kind();
    }

    @Test
    @DisplayName("nothing is sent to a cloud provider without consent, or to Gemini without a key")
    void consentAndKey() {
        ProviderException consent = assertThrows(ProviderException.class, () -> gemini(answering(200, "{}"), false)
                .complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(ProviderException.Kind.CONSENT_REQUIRED, consent.kind());
        ProviderException noKey = assertThrows(ProviderException.class, () -> new OpenAiCompatibleProvider(
                Endpoint.gemini("gemini-2.5-flash"), answering(200, "{}"), Optional::empty, () -> true)
                .complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(ProviderException.Kind.AUTH, noKey.kind());
        assertTrue(bodies.isEmpty(), "neither request was sent");
    }

    @Test
    @DisplayName("the local runtime needs no consent or key, and is asked not to think")
    void local() throws Exception {
        OpenAiCompatibleProvider local = new OpenAiCompatibleProvider(
                Endpoint.local(URI.create("http://127.0.0.1:41234"), "gemma-4-e2b", false),
                answering(200, "{\"choices\":[{\"message\":{\"content\":\"Ready.\"}}]}"), Optional::empty,
                () -> false);
        assertFalse(local.cloud());
        assertEquals("Ready.", local.complete(request(List.of(new ChatMessage.User("x"))), CancelToken.NONE)
                .message().text());
        assertTrue(bodies.get(0).contains("\"chat_template_kwargs\":{\"enable_thinking\":false}"));
        assertFalse(headers.get(0).containsKey("Authorization"));
    }

    @Test
    @DisplayName("an endpoint off this machine must be https and carry no credentials in its address")
    void endpointRules() {
        assertThrows(IllegalArgumentException.class,
                () -> Endpoint.custom(URI.create("http://example.com/v1/chat/completions"), "m"));
        assertThrows(IllegalArgumentException.class,
                () -> Endpoint.custom(URI.create("https://user:pw@example.com/v1/chat/completions"), "m"));
        assertThrows(IllegalArgumentException.class,
                () -> Endpoint.local(URI.create("http://192.168.1.4:8080"), "m", false));
        assertTrue(Endpoint.custom(URI.create("https://example.com/v1/chat/completions"), "m").cloud());
        assertFalse(Endpoint.custom(URI.create("http://localhost:8080/v1/chat/completions"), "m").cloud());
        assertThrows(IllegalArgumentException.class, () -> Endpoint.gemini(" "));
    }

    @Test
    @DisplayName("a cancelled request is reported as cancelled")
    void cancel() {
        CancelToken cancel = new CancelToken();
        cancel.cancel();
        ProviderException cancelled = assertThrows(ProviderException.class, () -> gemini(answering(200, "{}"), true)
                .complete(request(List.of(new ChatMessage.User("x"))), cancel));
        assertEquals(ProviderException.Kind.CANCELLED, cancelled.kind());
        assertEquals(Duration.ofSeconds(60), Endpoint.gemini("gemini-2.5-flash").timeout());
    }
}
