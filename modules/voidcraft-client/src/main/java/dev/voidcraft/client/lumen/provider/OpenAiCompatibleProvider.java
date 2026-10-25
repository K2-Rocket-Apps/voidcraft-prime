package dev.voidcraft.client.lumen.provider;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.client.lumen.chat.ToolCall;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * A chat model behind an OpenAI-compatible {@code /chat/completions} endpoint (ADR-0136 D10): Gemini, OpenRouter, a
 * player's own endpoint, or the local {@code llama-server}. One request per call, no streaming, tools as functions.
 *
 * <p><b>What is sent.</b> The conversation and the tool list, nothing else: no player id, no server address, no world
 * name. A cloud endpoint is refused before anything is sent unless the player consented to that provider.
 *
 * <p><b>What is kept.</b> The reply's words and tool calls. Each tool call is kept as the provider sent it, so fields
 * it requires back (Gemini's {@code thought_signature}) are echoed verbatim. A reasoning trace
 * ({@code reasoning_content}) is dropped: it is not part of the conversation and providers ask not to be sent it back.
 *
 * <p><b>Errors</b> become a {@link ProviderException} holding the HTTP status and the provider's own short message, cut
 * to {@value #MAX_ERROR_CHARS} characters; never the request, the headers or the key.
 */
public final class OpenAiCompatibleProvider implements ChatProvider {

    /** The longest provider error message kept. */
    public static final int MAX_ERROR_CHARS = 240;

    /** Bounds on an answer: a thought signature can be tens of kilobytes. */
    static final JsonParser.Limits ANSWER = new JsonParser.Limits(2_097_152, 32, 2_048, 8_192, 1_048_576, 64);

    private final Endpoint endpoint;
    private final HttpTransport transport;
    private final Supplier<Optional<String>> key;
    private final BooleanSupplier consented;

    /**
     * @param endpoint where to send
     * @param transport the HTTP seam
     * @param key the API key, read at each request from the player's credential store; empty for none
     * @param consented whether the player consented to this provider; asked only when the endpoint is off-machine
     */
    public OpenAiCompatibleProvider(Endpoint endpoint, HttpTransport transport, Supplier<Optional<String>> key,
            BooleanSupplier consented) {
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.key = Objects.requireNonNull(key, "key");
        this.consented = Objects.requireNonNull(consented, "consented");
    }

    @Override
    public Reply complete(Request request, CancelToken cancel) throws ProviderException {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(cancel, "cancel");
        if (cloud() && !consented.getAsBoolean()) {
            throw new ProviderException(ProviderException.Kind.CONSENT_REQUIRED, "Lumen has not been allowed to send"
                    + " conversations to " + endpoint.kind().name().toLowerCase(java.util.Locale.ROOT) + " yet.");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        Optional<String> secret = key.get();
        if (secret.isPresent() && !secret.get().isBlank()) {
            headers.put("Authorization", "Bearer " + secret.get().strip());
        } else if (endpoint.kind() != Endpoint.Kind.LOCAL && endpoint.kind() != Endpoint.Kind.CUSTOM) {
            throw new ProviderException(ProviderException.Kind.AUTH, "No API key is stored for "
                    + endpoint.kind().account() + ". Add one in Lumen's settings (Cloud).");
        }
        if (endpoint.kind() == Endpoint.Kind.OPENROUTER) {
            headers.put("X-Title", "Voidcraft Prime");
        }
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
            throw failure(response);
        }
        return parse(response.body());
    }

    @Override
    public String describe() {
        String name = switch (endpoint.kind()) {
            case LOCAL -> "the local model";
            case GEMINI -> "Gemini";
            case OPENROUTER -> "OpenRouter";
            case CUSTOM -> "your endpoint";
        };
        return name + " (" + endpoint.model() + ")";
    }

    @Override
    public boolean cloud() {
        return endpoint.cloud();
    }

    /** @return the endpoint */
    public Endpoint endpoint() {
        return endpoint;
    }

    String body(Request request) {
        JsonValue.ObjBuilder body = JsonValue.object()
                .put("model", endpoint.model())
                .put("messages", JsonValue.array(request.messages().stream().map(OpenAiCompatibleProvider::message)
                        .toList()))
                .put("max_tokens", request.maxTokens())
                .put("temperature", 0.3)
                .put("stream", false);
        if (!request.tools().isEmpty()) {
            List<JsonValue> tools = new ArrayList<>();
            for (ToolSpec tool : request.tools()) {
                tools.add(JsonValue.object().put("type", "function").put("function", JsonValue.object()
                        .put("name", tool.name())
                        .put("description", tool.description())
                        .put("parameters", tool.parameters()).build()).build());
            }
            body.put("tools", JsonValue.array(tools)).put("tool_choice", request.mustCallTool() ? "required" : "auto");
        }
        endpoint.reasoningEffort().ifPresent(effort -> body.put("reasoning_effort", effort));
        if (endpoint.kind() == Endpoint.Kind.LOCAL) {
            body.put("chat_template_kwargs", JsonValue.object().put("enable_thinking", endpoint.thinking()).build());
        }
        return body.build().toJson();
    }

    private static JsonValue message(ChatMessage message) {
        if (message instanceof ChatMessage.System system) {
            return JsonValue.object().put("role", "system").put("content", system.text()).build();
        }
        if (message instanceof ChatMessage.User user) {
            return JsonValue.object().put("role", "user").put("content", user.text()).build();
        }
        if (message instanceof ChatMessage.ToolResult result) {
            return JsonValue.object().put("role", "tool").put("tool_call_id", result.callId())
                    .put("name", result.tool()).put("content", result.content()).build();
        }
        ChatMessage.Assistant assistant = (ChatMessage.Assistant) message;
        JsonValue.ObjBuilder out = JsonValue.object().put("role", "assistant");
        if (assistant.text().isEmpty() && !assistant.toolCalls().isEmpty()) {
            out.put("content", JsonValue.NULL);
        } else {
            out.put("content", assistant.text());
        }
        if (!assistant.toolCalls().isEmpty()) {
            List<JsonValue> calls = new ArrayList<>();
            for (ToolCall call : assistant.toolCalls()) {
                calls.add(call.raw().map(raw -> (JsonValue) raw).orElseGet(() -> JsonValue.object()
                        .put("id", call.id()).put("type", "function")
                        .put("function", JsonValue.object().put("name", call.name())
                                .put("arguments", call.arguments()).build()).build()));
            }
            out.put("tool_calls", JsonValue.array(calls));
        }
        return out.build();
    }

    Reply parse(String text) throws ProviderException {
        JsonValue.Obj root;
        try {
            root = JsonParser.parseObject(text, ANSWER);
        } catch (JsonParser.JsonFormatException malformed) {
            throw new ProviderException(ProviderException.Kind.BAD_RESPONSE, describe()
                    + " answered with something that is not JSON.");
        }
        JsonValue.Obj choice = root.get("choices").filter(JsonValue.Arr.class::isInstance)
                .map(JsonValue.Arr.class::cast)
                .filter(choices -> !choices.values().isEmpty()).map(choices -> choices.values().get(0))
                .filter(JsonValue.Obj.class::isInstance).map(JsonValue.Obj.class::cast)
                .orElseThrow(() -> new ProviderException(ProviderException.Kind.BAD_RESPONSE, describe()
                        + " answered without a choice."));
        JsonValue.Obj message = choice.get("message").filter(JsonValue.Obj.class::isInstance)
                .map(JsonValue.Obj.class::cast)
                .orElseThrow(() -> new ProviderException(ProviderException.Kind.BAD_RESPONSE, describe()
                        + " answered without a message."));
        String words = content(message.get("content").orElse(JsonValue.NULL));
        List<ToolCall> calls = new ArrayList<>();
        JsonValue rawCalls = message.get("tool_calls").orElse(JsonValue.NULL);
        if (rawCalls instanceof JsonValue.Arr array) {
            int index = 0;
            for (JsonValue entry : array.values()) {
                index++;
                if (!(entry instanceof JsonValue.Obj call)) {
                    continue;
                }
                Optional<JsonValue.Obj> function = call.get("function").filter(JsonValue.Obj.class::isInstance)
                        .map(JsonValue.Obj.class::cast);
                Optional<String> name = function.flatMap(f -> f.string("name"));
                if (name.isEmpty()) {
                    continue;
                }
                JsonValue arguments = function.flatMap(f -> f.get("arguments")).orElse(JsonValue.object().build());
                String argumentText = arguments instanceof JsonValue.Str str ? str.value() : arguments.toJson();
                String id = call.string("id").filter(value -> !value.isBlank()).orElse("call_" + index);
                JsonValue.Obj echoed = call.string("id").isPresent() ? call : withId(call, id);
                calls.add(new ToolCall(id, name.get(), argumentText.isBlank() ? "{}" : argumentText,
                        Optional.of(echoed)));
            }
        }
        String finish = choice.string("finish_reason").orElse("");
        int prompt = 0;
        int completion = 0;
        if (root.get("usage").orElse(JsonValue.NULL) instanceof JsonValue.Obj usage) {
            prompt = usage.number("prompt_tokens").map(java.math.BigDecimal::intValue).orElse(0);
            completion = usage.number("completion_tokens").map(java.math.BigDecimal::intValue).orElse(0);
        }
        return new Reply(new ChatMessage.Assistant(words, calls), finish, prompt, completion);
    }

    private static JsonValue.Obj withId(JsonValue.Obj call, String id) {
        Map<String, JsonValue> members = new LinkedHashMap<>(call.members());
        members.put("id", JsonValue.of(id));
        return new JsonValue.Obj(members);
    }

    /** A message's words: a string, or (some providers) a list of text parts. */
    private static String content(JsonValue content) {
        if (content instanceof JsonValue.Str str) {
            return str.value().strip();
        }
        if (content instanceof JsonValue.Arr parts) {
            StringBuilder words = new StringBuilder();
            for (JsonValue part : parts.values()) {
                if (part instanceof JsonValue.Obj obj && obj.string("type").filter("text"::equals).isPresent()) {
                    obj.string("text").ifPresent(words::append);
                }
            }
            return words.toString().strip();
        }
        return "";
    }

    private ProviderException failure(HttpTransport.Response response) {
        int status = response.status();
        String said = providerMessage(response.body());
        ProviderException.Kind kind;
        if (status == 401 || status == 403) {
            kind = ProviderException.Kind.AUTH;
        } else if (status == 429) {
            kind = ProviderException.Kind.RATE_LIMITED;
        } else if (status >= 500) {
            kind = ProviderException.Kind.SERVER;
        } else {
            kind = ProviderException.Kind.REFUSED;
        }
        Optional<Duration> retryAfter = status == 429 || status >= 500
                ? response.retryAfter().or(() -> retryDelay(response.body()))
                : Optional.empty();
        // The wait goes before the provider's own words, which are cut short and open with boilerplate.
        String message = describe() + " answered HTTP " + status
                + retryAfter.map(wait -> " (try again in " + spoken(wait) + ")").orElse("")
                + (said.isEmpty() ? "." : ": " + said);
        return new ProviderException(kind, message, retryAfter);
    }

    /** Gemini's {@code google.rpc.RetryInfo}, {@code {"error":{"details":[{"retryDelay":"41s"}]}}}, or a list of it. */
    static Optional<Duration> retryDelay(String body) {
        JsonValue root;
        try {
            root = JsonParser.parse(body, ANSWER);
        } catch (JsonParser.JsonFormatException notJson) {
            return Optional.empty();
        }
        if (root instanceof JsonValue.Arr list && !list.values().isEmpty()) {
            root = list.values().get(0);
        }
        if (!(root instanceof JsonValue.Obj obj)
                || !(obj.get("error").orElse(null) instanceof JsonValue.Obj error)
                || !(error.get("details").orElse(null) instanceof JsonValue.Arr details)) {
            return Optional.empty();
        }
        for (JsonValue detail : details.values()) {
            Optional<String> delay = detail instanceof JsonValue.Obj info ? info.string("retryDelay")
                    : Optional.empty();
            if (delay.isPresent() && delay.get().matches("[0-9]{1,7}(\\.[0-9]{1,9})?s")) {
                String seconds = delay.get().substring(0, delay.get().length() - 1);
                return Optional.of(Duration.ofMillis(Math.round(Double.parseDouble(seconds) * 1000.0)));
            }
        }
        return Optional.empty();
    }

    /** A wait as a player reads it: {@code 41 s}, {@code 3 min}, {@code 21 h 8 min}. */
    static String spoken(Duration wait) {
        long seconds = Math.max(1, (wait.toMillis() + 999) / 1000);
        if (seconds < 120) {
            return seconds + " s";
        }
        long minutes = (seconds + 59) / 60;
        if (minutes < 120) {
            return minutes + " min";
        }
        return minutes / 60 + " h" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " min");
    }

    /** The provider's own short error message: {@code {"error":{"message":...}}}, or Gemini's list of those. */
    static String providerMessage(String body) {
        JsonValue root;
        try {
            root = JsonParser.parse(body, ANSWER);
        } catch (JsonParser.JsonFormatException notJson) {
            return "";
        }
        if (root instanceof JsonValue.Arr list && !list.values().isEmpty()) {
            root = list.values().get(0);
        }
        if (!(root instanceof JsonValue.Obj obj)) {
            return "";
        }
        String message = obj.get("error").filter(JsonValue.Obj.class::isInstance).map(JsonValue.Obj.class::cast)
                .flatMap(error -> error.string("message")).orElse("");
        message = message.replaceAll("[\\p{Cntrl}]", " ").strip();
        return message.length() > MAX_ERROR_CHARS ? message.substring(0, MAX_ERROR_CHARS) + "..." : message;
    }
}
