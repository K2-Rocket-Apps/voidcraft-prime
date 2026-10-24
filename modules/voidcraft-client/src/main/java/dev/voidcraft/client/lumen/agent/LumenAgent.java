package dev.voidcraft.client.lumen.agent;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.client.lumen.chat.ToolCall;
import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * One turn of Lumen's agent loop (ADR-0136 D8), on the player's machine: ask the model, carry each tool it asks for to
 * the server, give it the answers, and repeat until it answers in words, the player cancels, or a budget runs out.
 *
 * <p><b>Budgets.</b> At most {@value #MAX_ROUNDS} model rounds, {@value #MAX_CALLS_PER_ROUND} tool calls a round and
 * {@value #MAX_CALLS_PER_TURN} a turn, {@link #MAX_DURATION} of wall time, and {@link #TOOL_TIMEOUT} for one tool's
 * answer. The last round is asked with no tools, so a turn that reaches its limits still ends with words: what was
 * done, and that it stopped.
 *
 * <p><b>Authority.</b> None here. Each call goes to the server as the speaker's own request, and the server answers it
 * against the speaker's seat; a tool the catalog does not name is answered locally as unknown, without being sent.
 * Tool calls in a round are carried in order, one at a time, because order matters: take the Helm, then set a course.
 *
 * <p>Blocking; run on the agent's own thread, never the game's.
 */
public final class LumenAgent {

    /** The most model rounds in one turn. */
    public static final int MAX_ROUNDS = 12;

    /** The most tool calls carried from one model round. */
    public static final int MAX_CALLS_PER_ROUND = 6;

    /** The most tool calls in one turn. */
    public static final int MAX_CALLS_PER_TURN = 24;

    /** The longest one turn may run. */
    public static final Duration MAX_DURATION = Duration.ofMinutes(3);

    /** The longest one tool's answer is waited for. */
    public static final Duration TOOL_TIMEOUT = Duration.ofSeconds(15);

    /** The longest tool answer handed to the model, in characters. */
    public static final int MAX_RESULT_CHARS = 6_000;

    /** The longest model answer asked for, in tokens. */
    public static final int MAX_REPLY_TOKENS = 800;

    /** The longest thing a player may say in one turn, in characters. */
    public static final int MAX_UTTERANCE_CHARS = 2_000;

    private final ChatProvider provider;
    private final ToolGateway tools;
    private final LongSupplier clock;

    /**
     * @param provider the model
     * @param tools the server's tools
     * @param clock milliseconds, for the turn's time budget
     */
    public LumenAgent(ChatProvider provider, ToolGateway tools, LongSupplier clock) {
        this.provider = Objects.requireNonNull(provider, "provider");
        this.tools = Objects.requireNonNull(tools, "tools");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** @return the model this agent asks */
    public ChatProvider provider() {
        return provider;
    }

    /**
     * Runs one turn.
     *
     * @param conversation the player's conversation, appended to
     * @param utterance what they said
     * @param briefing the moment's state, read again every round
     * @param listener told of every step, on this thread
     * @param cancel stops the turn
     * @return how it ended
     */
    public AgentEvent.End run(Conversation conversation, String utterance, Briefing briefing,
            Consumer<AgentEvent> listener, CancelToken cancel) {
        Objects.requireNonNull(conversation, "conversation");
        Objects.requireNonNull(briefing, "briefing");
        Objects.requireNonNull(listener, "listener");
        Objects.requireNonNull(cancel, "cancel");
        String said = clean(Objects.requireNonNull(utterance, "utterance"));
        conversation.closeUnfinishedTurn();
        conversation.append(new ChatMessage.User(said));
        long started = clock.getAsLong();
        int rounds = 0;
        int calls = 0;
        while (true) {
            if (cancel.cancelled()) {
                return finish(conversation, listener, AgentEvent.End.CANCELLED, rounds, calls);
            }
            boolean outOfTime = clock.getAsLong() - started > MAX_DURATION.toMillis();
            boolean lastRound = rounds == MAX_ROUNDS - 1 || calls >= MAX_CALLS_PER_TURN || outOfTime;
            if (rounds >= MAX_ROUNDS) {
                return finish(conversation, listener, AgentEvent.End.ROUND_LIMIT, rounds, calls);
            }
            rounds++;
            listener.accept(new AgentEvent.Thinking(rounds));
            Briefing.Catalog catalog = briefing.catalog().get();
            List<ChatMessage> messages = new ArrayList<>();
            messages.add(new ChatMessage.System(SystemPrompt.write(briefing) + (lastRound
                    ? "\nThis is your last step for this order: answer in words now, saying what was done and what"
                            + " was not."
                    : "")));
            messages.addAll(conversation.messages());
            ChatProvider.Reply reply;
            try {
                reply = provider.complete(new ChatProvider.Request(messages,
                        lastRound ? List.of() : specs(catalog, briefing.offerUnavailable()), MAX_REPLY_TOKENS),
                        cancel);
            } catch (ProviderException failed) {
                if (failed.kind() == ProviderException.Kind.CANCELLED || cancel.cancelled()) {
                    return finish(conversation, listener, AgentEvent.End.CANCELLED, rounds, calls);
                }
                listener.accept(new AgentEvent.Failed(failed.kind(), failed.getMessage()));
                return finish(conversation, listener, AgentEvent.End.FAILED, rounds, calls);
            }
            ChatMessage.Assistant answer = reply.message();
            if (answer.toolCalls().isEmpty() || lastRound) {
                // The last round was offered no tools, so whatever it asked for is ignored: it answers in words.
                AgentEvent.End end = !lastRound ? AgentEvent.End.ANSWERED
                        : outOfTime ? AgentEvent.End.TIME_LIMIT
                        : calls >= MAX_CALLS_PER_TURN ? AgentEvent.End.TOOL_LIMIT
                        : AgentEvent.End.ROUND_LIMIT;
                String text = !answer.text().isBlank() ? answer.text()
                        : end == AgentEvent.End.ANSWERED ? "Done."
                        : "I stopped before finishing that order; ask me to continue.";
                conversation.append(new ChatMessage.Assistant(text, List.of()));
                listener.accept(new AgentEvent.Replied(text));
                listener.accept(new AgentEvent.Finished(end, rounds, calls));
                return end;
            }
            conversation.append(answer);
            int thisRound = 0;
            for (ToolCall call : answer.toolCalls()) {
                if (cancel.cancelled()) {
                    break;
                }
                String content;
                if (thisRound >= MAX_CALLS_PER_ROUND || calls >= MAX_CALLS_PER_TURN) {
                    content = result(LumenToolStatus.RATE_LIMITED, JsonValue.object().put("explanation",
                            "Not carried out: too many tool calls in one step. Ask again for the rest.").build()
                            .toJson());
                } else {
                    thisRound++;
                    calls++;
                    listener.accept(new AgentEvent.ToolRequested(call.id(), call.name(), call.arguments()));
                    ToolGateway.Outcome outcome = carry(catalog, call, cancel);
                    listener.accept(new AgentEvent.ToolAnswered(call.id(), call.name(), outcome.status(),
                            outcome.body()));
                    content = result(outcome.status(), outcome.body());
                }
                conversation.append(new ChatMessage.ToolResult(call.id(), call.name(), content));
            }
        }
    }

    private AgentEvent.End finish(Conversation conversation, Consumer<AgentEvent> listener, AgentEvent.End end,
            int rounds, int calls) {
        conversation.closeUnfinishedTurn();
        listener.accept(new AgentEvent.Finished(end, rounds, calls));
        return end;
    }

    /** One tool call to the server, or a local answer for a tool the catalog does not name. */
    private ToolGateway.Outcome carry(Briefing.Catalog catalog, ToolCall call, CancelToken cancel) {
        boolean known = catalog.tools().stream().anyMatch(tool -> tool.name().equals(call.name()));
        if (!known) {
            return new ToolGateway.Outcome(LumenToolStatus.UNKNOWN_TOOL, JsonValue.object().put("explanation",
                    "There is no tool named '" + call.name() + "'.").build().toJson());
        }
        // The deadline runs from the request, not from whenever the gateway returned it.
        long deadline = clock.getAsLong() + TOOL_TIMEOUT.toMillis();
        CompletableFuture<ToolGateway.Outcome> answer = tools.call(call.name(), call.arguments());
        cancel.onCancel(() -> answer.cancel(true));
        while (true) {
            try {
                return answer.get(100, TimeUnit.MILLISECONDS);
            } catch (TimeoutException waiting) {
                if (cancel.cancelled()) {
                    return new ToolGateway.Outcome(LumenToolStatus.TIMED_OUT, "{\"explanation\":\"Cancelled.\"}");
                }
                if (clock.getAsLong() > deadline) {
                    answer.cancel(true);
                    return new ToolGateway.Outcome(LumenToolStatus.TIMED_OUT, JsonValue.object().put("explanation",
                            "The ship did not answer in time; its state is unknown, so read it before acting again.")
                            .build().toJson());
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return new ToolGateway.Outcome(LumenToolStatus.TIMED_OUT, "{\"explanation\":\"Interrupted.\"}");
            } catch (ExecutionException | java.util.concurrent.CancellationException lost) {
                return new ToolGateway.Outcome(LumenToolStatus.UNAVAILABLE, JsonValue.object().put("explanation",
                        "The request could not reach the ship.").build().toJson());
            }
        }
    }

    /** The tools offered this round: every available one, and the others too when the briefing says so. */
    static List<ChatProvider.ToolSpec> specs(Briefing.Catalog catalog, boolean offerUnavailable) {
        List<ChatProvider.ToolSpec> specs = new ArrayList<>();
        for (LumenToolEntry tool : catalog.tools()) {
            if (!tool.available() && !offerUnavailable) {
                continue;
            }
            JsonValue.Obj parameters;
            try {
                parameters = JsonParser.parseObject(tool.parametersJson(), JsonParser.Limits.DOCUMENT);
            } catch (JsonParser.JsonFormatException malformed) {
                continue;
            }
            String description = tool.available() ? tool.description()
                    : "[Unavailable now: " + tool.unavailableReason() + "] " + tool.description();
            specs.add(new ChatProvider.ToolSpec(tool.name(), description, parameters));
        }
        return specs;
    }

    /** A tool's answer as the model reads it: its status and its body in one JSON object, bounded. */
    static String result(LumenToolStatus status, String body) {
        Map<String, JsonValue> members = new LinkedHashMap<>();
        members.put("status", JsonValue.of(status.name()));
        try {
            JsonValue.Obj parsed = JsonParser.parseObject(body, JsonParser.Limits.DOCUMENT);
            members.putAll(parsed.members());
        } catch (JsonParser.JsonFormatException notAnObject) {
            members.put("body", JsonValue.of(body));
        }
        String json = new JsonValue.Obj(members).toJson();
        if (json.length() <= MAX_RESULT_CHARS) {
            return json;
        }
        String partial = body.length() > MAX_RESULT_CHARS - 200 ? body.substring(0, MAX_RESULT_CHARS - 200) : body;
        return JsonValue.object().put("status", status.name()).put("truncated", true).put("partial", partial)
                .build().toJson();
    }

    private static String clean(String utterance) {
        String cleaned = utterance.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ").strip();
        return cleaned.length() > MAX_UTTERANCE_CHARS ? cleaned.substring(0, MAX_UTTERANCE_CHARS) : cleaned;
    }
}
