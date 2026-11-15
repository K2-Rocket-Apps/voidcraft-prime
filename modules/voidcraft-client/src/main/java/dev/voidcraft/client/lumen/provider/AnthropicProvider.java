package dev.voidcraft.client.lumen.provider;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.client.lumen.chat.ToolCall;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Claude through Anthropic's native Messages API ({@code POST /v1/messages}). One request per call, no streaming, tools
 * as {@code tool_use} blocks.
 *
 * <p><b>What is sent.</b> The same as every cloud provider (ADR-0136 D10): the conversation and the tool list, nothing
 * else. Nothing is sent before the player has consented to Anthropic.
 *
 * <p><b>Thinking.</b> The Claude 5 models always think, so a tool-using turn's {@code thinking} blocks must go back
 * with it, unchanged, or the next request is refused. They are kept inside the first tool call's {@code raw} object
 * under {@value #THINKING_KEY}, never sent as part of the call, and dropped with the call when another model takes
 * the conversation up. Their text is empty (the API's default is to omit it); only the signature matters.
 *
 * <p><b>Forced tool use.</b> {@code tool_choice} {@code any} is refused by the newest models, so {@link
 * ChatProvider.Request#mustCallTool()} is asked for in the system prompt instead.
 *
 * <p><b>Errors</b> are reduced to the HTTP status and Anthropic's own short message, as for every provider.
 */
public final class AnthropicProvider implements ChatProvider {

    /** The API version this wire format was written against. */
    static final String VERSION = "2023-06-01";

    /** Where a turn's thinking blocks ride, inside its first tool call's raw object. */
    static final String THINKING_KEY = "voidcraft_thinking";

    private static final String MUST_CALL = "\n\nThis reply must call one of the tools. Do not answer in words alone.";

    private final Endpoint endpoint;
    private final HttpTransport transport;
    private final Supplier<Optional<String>> key;
    private final BooleanSupplier consented;

    /**
     * @param endpoint where to send, from {@link Endpoint#anthropic}
     * @param transport the HTTP seam
     * @param key the API key, read at each request from the player's credential store
     * @param consented whether the player consented to Anthropic, asked at each request
     */
    public AnthropicProvider(Endpoint endpoint, HttpTransport transport, Supplier<Optional<String>> key,
            BooleanSupplier consented) {
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.key = Objects.requireNonNull(key, "key");
        this.consented = Objects.requireNonNull(consented, "consented");
        if (endpoint.kind() != Endpoint.Kind.ANTHROPIC) {
            throw new IllegalArgumentException("not an Anthropic endpoint");
        }
    }

    @Override
    public Reply complete(Request request, CancelToken cancel) throws ProviderException {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(cancel, "cancel");
        if (!consented.getAsBoolean()) {
            throw new ProviderException(ProviderException.Kind.CONSENT_REQUIRED,
                    "Lumen has not been allowed to send conversations to Claude yet.");
        }
        Optional<String> secret = key.get();
        if (secret.isEmpty() || secret.get().isBlank()) {
            throw new ProviderException(ProviderException.Kind.AUTH, "No API key is stored for "
                    + endpoint.kind().account() + ". Add one in Lumen's settings (Cloud).");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-api-key", secret.get().strip());
        headers.put("anthropic-version", VERSION);
        HttpTransport.Response response;
        try {
            cancel.check();
            response = transport.post(endpoint.chatCompletions(), headers, body(request), endpoint.timeout(), cancel);
        } catch (CancelToken.CancelledException | InterruptedException stopped) {
            throw new ProviderException(ProviderException.Kind.CANCELLED, "Cancelled.");
        } catch (IOException unreachable) {
            throw new ProviderException(ProviderException.Kind.NETWORK, describe() + " could not be reached ("
                    + unreachable.getClass().getSimpleName() + ").");
        }
        if (cancel.cancelled()) {
            throw new ProviderException(ProviderException.Kind.CANCELLED, "Cancelled.");
        }
        if (response.status() != 200) {
            throw ProviderFailures.of(describe(), response);
        }
        return parse(response.body());
    }

    @Override
    public String describe() {
        return "Claude (" + endpoint.model() + ")";
    }

    @Override
    public boolean cloud() {
        return true;
    }

    String body(Request request) {
        StringBuilder system = new StringBuilder();
        List<Turn> turns = new ArrayList<>();
        for (ChatMessage message : request.messages()) {
            if (message instanceof ChatMessage.System text) {
                if (!system.isEmpty()) {
                    system.append("\n\n");
                }
                system.append(text.text());
            } else if (message instanceof ChatMessage.User user) {
                add(turns, "user", JsonValue.object().put("type", "text").put("text", user.text()).build());
            } else if (message instanceof ChatMessage.ToolResult result) {
                add(turns, "user", JsonValue.object().put("type", "tool_result").put("tool_use_id", result.callId())
                        .put("content", result.content()).build());
            } else {
                assistant(turns, (ChatMessage.Assistant) message);
            }
        }
        if (request.mustCallTool() && !request.tools().isEmpty()) {
            system.append(MUST_CALL);
        }
        JsonValue.ObjBuilder body = JsonValue.object()
                .put("model", endpoint.model())
                .put("max_tokens", request.maxTokens())
                .put("messages", JsonValue.array(turns.stream().map(Turn::json).toList()));
        if (!system.isEmpty()) {
            body.put("system", system.toString());
        }
        if (!request.tools().isEmpty()) {
            List<JsonValue> tools = new ArrayList<>();
            for (ToolSpec tool : request.tools()) {
                tools.add(JsonValue.object().put("name", tool.name()).put("description", tool.description())
                        .put("input_schema", tool.parameters()).build());
            }
            body.put("tools", JsonValue.array(tools)).put("tool_choice", JsonValue.object().put("type", "auto")
                    .build());
        }
        endpoint.reasoningEffort().ifPresent(effort -> body.put("output_config",
                JsonValue.object().put("effort", effort).build()));
        return body.build().toJson();
    }

    /** Appends a block to the last turn when it has the same role: the API wants a tool's answers in one message. */
    private static void add(List<Turn> turns, String role, JsonValue block) {
        if (!turns.isEmpty() && turns.get(turns.size() - 1).role.equals(role)) {
            turns.get(turns.size() - 1).blocks.add(block);
            return;
        }
        Turn turn = new Turn(role);
        turn.blocks.add(block);
        turns.add(turn);
    }

    private static void assistant(List<Turn> turns, ChatMessage.Assistant message) {
        List<ToolCall> calls = message.toolCalls();
        if (!calls.isEmpty()) {
            calls.get(0).raw().flatMap(raw -> raw.get(THINKING_KEY)).filter(JsonValue.Arr.class::isInstance)
                    .map(JsonValue.Arr.class::cast).ifPresent(blocks -> blocks.values()
                            .forEach(block -> add(turns, "assistant", block)));
        }
        if (!message.text().isBlank()) {
            add(turns, "assistant", JsonValue.object().put("type", "text").put("text", message.text()).build());
        }
        for (ToolCall call : calls) {
            add(turns, "assistant", JsonValue.object().put("type", "tool_use").put("id", call.id())
                    .put("name", call.name()).put("input", input(call.arguments())).build());
        }
    }

    private static JsonValue input(String arguments) {
        try {
            return JsonParser.parseObject(arguments, OpenAiCompatibleProvider.ANSWER);
        } catch (JsonParser.JsonFormatException notAnObject) {
            return JsonValue.object().build();
        }
    }

    Reply parse(String text) throws ProviderException {
        JsonValue.Obj root;
        try {
            root = JsonParser.parseObject(text, OpenAiCompatibleProvider.ANSWER);
        } catch (JsonParser.JsonFormatException malformed) {
            throw new ProviderException(ProviderException.Kind.BAD_RESPONSE, describe()
                    + " answered with something that is not JSON.");
        }
        JsonValue.Arr content = root.get("content").filter(JsonValue.Arr.class::isInstance)
                .map(JsonValue.Arr.class::cast).orElseThrow(() -> new ProviderException(
                        ProviderException.Kind.BAD_RESPONSE, describe() + " answered without content."));
        String stop = root.string("stop_reason").orElse("");
        if (stop.equals("refusal")) {
            String why = root.get("stop_details").filter(JsonValue.Obj.class::isInstance)
                    .map(JsonValue.Obj.class::cast).flatMap(details -> details.string("category")).orElse("");
            throw new ProviderException(ProviderException.Kind.REFUSED, describe() + " declined this request"
                    + (why.isEmpty() ? "." : " (" + why + ")."));
        }
        StringBuilder words = new StringBuilder();
        List<JsonValue> thinking = new ArrayList<>();
        List<JsonValue.Obj> uses = new ArrayList<>();
        for (JsonValue block : content.values()) {
            if (!(block instanceof JsonValue.Obj obj)) {
                continue;
            }
            String type = obj.string("type").orElse("");
            switch (type) {
                case "text" -> obj.string("text").ifPresent(words::append);
                case "thinking", "redacted_thinking" -> thinking.add(obj);
                case "tool_use" -> uses.add(obj);
                default -> {
                    // A server tool's block or one not yet invented: not part of what Lumen asked for.
                }
            }
        }
        List<ToolCall> calls = new ArrayList<>();
        int index = 0;
        for (JsonValue.Obj use : uses) {
            index++;
            Optional<String> name = use.string("name");
            if (name.isEmpty()) {
                continue;
            }
            String id = use.string("id").filter(value -> !value.isBlank()).orElse("toolu_" + index);
            JsonValue input = use.get("input").orElse(JsonValue.object().build());
            Map<String, JsonValue> members = new LinkedHashMap<>(use.members());
            members.put("id", JsonValue.of(id));
            if (calls.isEmpty() && !thinking.isEmpty()) {
                members.put(THINKING_KEY, JsonValue.array(thinking));
            }
            calls.add(new ToolCall(id, name.get(), input.toJson(), Optional.of(new JsonValue.Obj(members))));
        }
        int prompt = 0;
        int completion = 0;
        if (root.get("usage").orElse(JsonValue.NULL) instanceof JsonValue.Obj usage) {
            prompt = usage.number("input_tokens").map(java.math.BigDecimal::intValue).orElse(0);
            completion = usage.number("output_tokens").map(java.math.BigDecimal::intValue).orElse(0);
        }
        return new Reply(new ChatMessage.Assistant(words.toString().strip(), calls), stop, prompt, completion);
    }

    /** One message being built: a role and its content blocks. */
    private static final class Turn {
        private final String role;
        private final List<JsonValue> blocks = new ArrayList<>();

        private Turn(String role) {
            this.role = role;
        }

        JsonValue json() {
            return JsonValue.object().put("role", role).put("content", JsonValue.array(blocks)).build();
        }
    }
}
