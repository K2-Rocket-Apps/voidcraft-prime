package dev.voidcraft.client.lumen.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProviderFactory;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Claude through the native Messages API, and Mistral through the OpenAI-compatible provider (ADR-0136 D10). */
class AnthropicProviderTest {

    private static final String KEY = "sk-ant-test-secret-0123456789";

    private final List<String> bodies = new ArrayList<>();
    private final List<Map<String, String>> headers = new ArrayList<>();
    private final List<URI> uris = new ArrayList<>();

    private HttpTransport answering(int status, String body) {
        return (uri, sentHeaders, sentBody, timeout, cancel) -> {
            uris.add(uri);
            headers.add(sentHeaders);
            bodies.add(sentBody);
            return new HttpTransport.Response(status, body, Optional.of(Duration.ofSeconds(7)));
        };
    }

    private AnthropicProvider claude(HttpTransport transport, boolean consented) {
        return new AnthropicProvider(Endpoint.anthropic("claude-sonnet-5-5"), transport, () -> Optional.of(KEY),
                () -> consented);
    }

    private static ChatProvider.Request request(boolean mustCallTool, List<ChatMessage> messages) {
        return new ChatProvider.Request(messages, List.of(new ChatProvider.ToolSpec("helm_status", "Reads the Helm.",
                JsonValue.object().put("type", "object").build())), 200, mustCallTool);
    }

    private static JsonValue.Obj parse(String text) throws Exception {
        return JsonParser.parseObject(text, OpenAiCompatibleProvider.ANSWER);
    }

    @Test
    @DisplayName("a tool turn round-trips: tool_use parsed, thinking kept and echoed, results merged into one message")
    void toolLoop() throws Exception {
        String answer = "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"stop_reason\":\"tool_use\","
                + "\"content\":[{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"SIG==\"},"
                + "{\"type\":\"text\",\"text\":\"Checking.\"},"
                + "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"helm_status\",\"input\":{\"x\":1}},"
                + "{\"type\":\"tool_use\",\"id\":\"toolu_2\",\"name\":\"helm_status\",\"input\":{}}],"
                + "\"usage\":{\"input_tokens\":120,\"output_tokens\":9}}";
        AnthropicProvider provider = claude(answering(200, answer), true);
        ChatProvider.Reply reply = provider.complete(request(false, List.of(new ChatMessage.System("be brief"),
                new ChatMessage.User("status?"))), CancelToken.NONE);
        assertEquals("Checking.", reply.message().text());
        assertEquals(2, reply.message().toolCalls().size());
        assertEquals("toolu_1", reply.message().toolCalls().get(0).id());
        assertEquals("{\"x\":1}", reply.message().toolCalls().get(0).arguments());
        assertEquals(120, reply.promptTokens());
        assertEquals(9, reply.completionTokens());

        JsonValue.Obj first = parse(bodies.get(0));
        assertEquals("claude-sonnet-5-5", first.string("model").orElseThrow());
        assertEquals("be brief", first.string("system").orElseThrow());
        assertEquals("low", ((JsonValue.Obj) first.get("output_config").orElseThrow()).string("effort")
                .orElseThrow());
        assertEquals(KEY, headers.get(0).get("x-api-key"));
        assertEquals("2023-06-01", headers.get(0).get("anthropic-version"));
        assertEquals(Endpoint.ANTHROPIC, uris.get(0));
        assertFalse(first.members().containsKey("temperature"), "sampling is left to the model");

        provider.complete(request(false, List.of(new ChatMessage.User("status?"), reply.message(),
                new ChatMessage.ToolResult("toolu_1", "helm_status", "{\"a\":1}"),
                new ChatMessage.ToolResult("toolu_2", "helm_status", "{\"a\":2}"))), CancelToken.NONE);
        String second = bodies.get(1);
        assertFalse(second.contains(AnthropicProvider.THINKING_KEY), "the private carrier is never sent");
        JsonValue.Arr messages = (JsonValue.Arr) parse(second).get("messages").orElseThrow();
        assertEquals(3, messages.values().size(), "user, assistant, one user message holding both results");
        JsonValue.Arr assistant = (JsonValue.Arr) ((JsonValue.Obj) messages.values().get(1)).get("content")
                .orElseThrow();
        assertEquals("thinking", ((JsonValue.Obj) assistant.values().get(0)).string("type").orElseThrow());
        assertEquals("SIG==", ((JsonValue.Obj) assistant.values().get(0)).string("signature").orElseThrow());
        assertEquals("text", ((JsonValue.Obj) assistant.values().get(1)).string("type").orElseThrow());
        JsonValue.Obj use = (JsonValue.Obj) assistant.values().get(2);
        assertEquals("tool_use", use.string("type").orElseThrow());
        assertEquals("toolu_1", use.string("id").orElseThrow());
        assertEquals(JsonValue.of(1), ((JsonValue.Obj) use.get("input").orElseThrow()).get("x").orElseThrow());
        JsonValue.Obj results = (JsonValue.Obj) messages.values().get(2);
        assertEquals("user", results.string("role").orElseThrow());
        JsonValue.Arr blocks = (JsonValue.Arr) results.get("content").orElseThrow();
        assertEquals(2, blocks.values().size());
        assertEquals("tool_result", ((JsonValue.Obj) blocks.values().get(1)).string("type").orElseThrow());
        assertEquals("toolu_2", ((JsonValue.Obj) blocks.values().get(1)).string("tool_use_id").orElseThrow());
    }

    @Test
    @DisplayName("tool use is never forced with tool_choice any: the newest models refuse it, so the system says so")
    void forcedToolUse() throws Exception {
        AnthropicProvider provider = claude(answering(200, "{\"content\":[],\"stop_reason\":\"end_turn\"}"), true);
        provider.complete(request(true, List.of(new ChatMessage.System("be brief"), new ChatMessage.User("go"))),
                CancelToken.NONE);
        JsonValue.Obj body = parse(bodies.get(0));
        assertEquals("auto", ((JsonValue.Obj) body.get("tool_choice").orElseThrow()).string("type").orElseThrow());
        assertTrue(body.string("system").orElseThrow().contains("must call one of the tools"));
    }

    @Test
    @DisplayName("an older model is sent no effort, and a custom id is never rewritten")
    void effortOnlyForTheNewModels() {
        assertTrue(Endpoint.anthropic("claude-haiku-5-5").reasoningEffort().isPresent());
        assertTrue(Endpoint.anthropic("claude-opus-5").reasoningEffort().isPresent());
        assertTrue(Endpoint.anthropic("claude-haiku-4-5").reasoningEffort().isEmpty());
        assertTrue(Endpoint.anthropic("claude-sonnet-5-5-preview").reasoningEffort().isEmpty());
    }

    @Test
    @DisplayName("nothing is sent without consent or a key, and an error never quotes the key or the request")
    void consentKeyAndErrors() {
        AnthropicProvider unconsented = claude(answering(200, "{}"), false);
        assertEquals(ProviderException.Kind.CONSENT_REQUIRED, assertThrows(ProviderException.class,
                () -> unconsented.complete(request(false, List.of(new ChatMessage.User("x"))), CancelToken.NONE))
                .kind());
        assertTrue(bodies.isEmpty(), "no request left the machine");

        AnthropicProvider keyless = new AnthropicProvider(Endpoint.anthropic("claude-sonnet-5-5"),
                answering(200, "{}"), Optional::empty, () -> true);
        assertEquals(ProviderException.Kind.AUTH, assertThrows(ProviderException.class,
                () -> keyless.complete(request(false, List.of(new ChatMessage.User("x"))), CancelToken.NONE))
                .kind());

        String limited = "{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"slow down\"}}";
        ProviderException busy = assertThrows(ProviderException.class, () -> claude(answering(429, limited), true)
                .complete(request(false, List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(ProviderException.Kind.RATE_LIMITED, busy.kind());
        assertEquals(Optional.of(Duration.ofSeconds(7)), busy.retryAfter());
        assertTrue(busy.getMessage().contains("slow down"));
        assertFalse(busy.getMessage().contains(KEY));

        assertEquals(ProviderException.Kind.AUTH, assertThrows(ProviderException.class, () -> claude(
                answering(401, "{\"error\":{\"message\":\"invalid x-api-key\"}}"), true).complete(
                        request(false, List.of(new ChatMessage.User("x"))), CancelToken.NONE)).kind());
        assertEquals(ProviderException.Kind.SERVER, assertThrows(ProviderException.class, () -> claude(
                answering(529, "{\"error\":{\"message\":\"Overloaded\"}}"), true).complete(
                        request(false, List.of(new ChatMessage.User("x"))), CancelToken.NONE)).kind());
    }

    @Test
    @DisplayName("a refusal stop is reported as the model declining, not as an empty answer")
    void refusal() {
        String refused = "{\"content\":[],\"stop_reason\":\"refusal\",\"stop_details\":{\"type\":\"refusal\","
                + "\"category\":\"cyber\"}}";
        ProviderException declined = assertThrows(ProviderException.class, () -> claude(answering(200, refused), true)
                .complete(request(false, List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertEquals(ProviderException.Kind.REFUSED, declined.kind());
        assertTrue(declined.getMessage().contains("cyber"));
    }

    @Test
    @DisplayName("Mistral is sent to its own endpoint with a bearer key, and its top-level error message is read")
    void mistral() throws Exception {
        OpenAiCompatibleProvider provider = new OpenAiCompatibleProvider(Endpoint.mistral("mistral-large-latest"),
                answering(200, "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"OK\"}}]}"),
                () -> Optional.of(KEY), () -> true);
        assertEquals("OK", provider.complete(request(false, List.of(new ChatMessage.User("x"))), CancelToken.NONE)
                .message().text());
        assertEquals(Endpoint.MISTRAL, uris.get(0));
        assertEquals("Bearer " + KEY, headers.get(0).get("Authorization"));
        assertEquals("Mistral (mistral-large-latest)", provider.describe());

        OpenAiCompatibleProvider refused = new OpenAiCompatibleProvider(Endpoint.mistral("mistral-large-latest"),
                answering(422, "{\"object\":\"error\",\"message\":\"Invalid model\",\"type\":\"invalid_model\"}"),
                () -> Optional.of(KEY), () -> true);
        ProviderException failed = assertThrows(ProviderException.class, () -> refused.complete(
                request(false, List.of(new ChatMessage.User("x"))), CancelToken.NONE));
        assertTrue(failed.getMessage().contains("Invalid model"));
    }

    @Test
    @DisplayName("the factory builds the native provider for Claude and the compatible one for Mistral, each under"
            + " its own key account")
    void factory() {
        List<String> accounts = new ArrayList<>();
        ProviderFactory factory = new ProviderFactory(answering(200, "{}"), account -> {
            accounts.add(account);
            return Optional.of(KEY);
        }, Optional::empty);
        LumenSettings base = LumenSettings.DEFAULTS.withMode(LumenSettings.Mode.CLOUD);
        for (LumenSettings.CloudProvider provider : List.of(LumenSettings.CloudProvider.ANTHROPIC,
                LumenSettings.CloudProvider.MISTRAL)) {
            LumenSettings settings = base.withCloud(new LumenSettings.Cloud(provider, provider.defaultModel()));
            assertTrue(factory.choose(settings).problem().orElse("").contains("allowed to send"),
                    "no consent, no model");
            ChatProvider chosen = factory.choose(settings.withConsent(provider, true)).provider().orElseThrow();
            assertTrue(chosen.cloud());
            assertEquals(provider == LumenSettings.CloudProvider.ANTHROPIC, chosen instanceof AnthropicProvider);
            assertTrue(chosen.describe().contains(provider.defaultModel()));
        }
        assertTrue(LumenSettings.CloudProvider.ANTHROPIC.knownModels().contains("claude-opus-5-5"));
        for (LumenSettings.CloudProvider provider : LumenSettings.CloudProvider.values()) {
            assertTrue(provider.knownModels().isEmpty() || provider.knownModels().contains(provider.defaultModel()),
                    provider + " lists its default");
        }
    }
}
