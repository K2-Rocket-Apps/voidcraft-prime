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
import java.util.concurrent.CountDownLatch;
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
 * <p><b>A busy provider.</b> A model that answers "rate limited" or a server error is asked again at most
 * {@value #MAX_RETRIES} times a turn, after the wait it asked for, but only when that wait is no longer than
 * {@link #MAX_RETRY_WAIT} and fits in the turn: a per-minute limit is waited out, and a daily one ends the turn at once
 * with when it lifts. A free key reaches a per-minute limit in the middle of a multi-step order; without this, the
 * order would stop half done.
 *
 * <p><b>A tool named, not called.</b> A small model sometimes writes "Calling systems_overview" as its answer instead
 * of calling it. An answer in words that names one of the tools offered, on a round that may still call tools, is not
 * taken as the answer: the round is asked again, once a turn, with a note to call the tool instead.
 *
 * <p><b>A claim no tool backs.</b> A computer never reports an action no tool performed. An answer that says something
 * was done or is happening ({@link ActionClaims}) when no action tool answered APPLIED this turn is not taken as the
 * answer either: it is not kept, shown or spoken, and the round is asked again, once a turn, with a note that nothing
 * was sent. A second such answer is shown after "No command was sent.", which is true whatever the model said.
 *
 * <p><b>The catalog after an action.</b> An action that answered APPLIED can change which tools the computer can use
 * (it took a console), so the next round waits up to {@link #FRESH_CATALOG_WAIT} for a catalog received after that
 * answer. One received before it, even during the same round, was computed before the order was decided: the reply to
 * the catalog request every submit makes arrives while the model is still thinking (ADR-0141 D6).
 *
 * <p><b>Cancelled.</b> A model reply or tool answer that arrives after the turn is cancelled is not kept or shown,
 * so nothing of a cancelled turn lands in the conversation the next turn reads.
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

    /** How long the next round waits for the catalog that follows an applied action, at most. */
    static final Duration FRESH_CATALOG_WAIT = Duration.ofMillis(1_500);

    /** The longest tool answer handed to the model, in characters. */
    public static final int MAX_RESULT_CHARS = 6_000;

    /** The longest model answer asked for, in tokens. */
    public static final int MAX_REPLY_TOKENS = 800;

    /** The longest thing a player may say in one turn, in characters. */
    public static final int MAX_UTTERANCE_CHARS = 2_000;

    /**
     * The most characters of tool names, descriptions and schemas offered to a model in one round. The server's own
     * catalog of 45 tools was about 14,000 (2026-10-24), and of 71 tools about 28,900 (2026-11-28).
     */
    public static final int MAX_CATALOG_CHARS = 48_000;

    /** The most times one turn asks a busy or rate-limited model again. */
    public static final int MAX_RETRIES = 2;

    /** The longest wait before asking again; a provider that asks for longer ends the turn. */
    public static final Duration MAX_RETRY_WAIT = Duration.ofSeconds(30);

    /** The wait when a rate-limited provider does not say how long. */
    static final Duration RATE_LIMIT_WAIT = Duration.ofSeconds(10);

    /** The wait when a provider's server fails and does not say how long. */
    static final Duration SERVER_WAIT = Duration.ofSeconds(3);

    /** The most times one turn asks again after an answer that named a tool instead of calling it. */
    public static final int MAX_REASKS = 1;

    /** Added to the next round's prompt after an answer that named a tool instead of calling it. */
    static final String CALL_NOTE = "\nYour last answer wrote the name of a tool instead of calling it. Call tools"
            + " with a tool call, never by writing their names; if the order needs a tool, call it now.";

    /** The most times one turn asks again after an answer that claimed an action no tool performed. */
    public static final int MAX_CLAIM_NUDGES = 1;

    /** Added to the next round's prompt after an answer that claimed an action no tool performed. */
    static final String CLAIM_NOTE = "\nYour last answer said something was done, but no command was sent in this"
            + " turn, so nothing has been done. If the crew's message asks for something to be done, call the tools"
            + " that do it now. If it cannot be done, say so plainly. Do not say anything was done unless a tool"
            + " answered APPLIED.";

    /** Put before an answer that still claims an action no tool performed, so the player is never misled. */
    static final String NOTHING_SENT = "No command was sent.";

    /** Added to the prompt of the turn's last round, which is offered no tools. */
    static final String LAST_NOTE = "\nThis is your last step for this order: answer in words now, saying what was"
            + " done and what was not.";

    /** Waits before a model is asked again. */
    @FunctionalInterface
    public interface Pause {

        /** Waits, returning early when the turn is cancelled. */
        Pause SYSTEM = (millis, cancel) -> {
            CountDownLatch cancelled = new CountDownLatch(1);
            cancel.onCancel(cancelled::countDown);
            cancelled.await(millis, TimeUnit.MILLISECONDS);
        };

        /**
         * @param millis how long
         * @param cancel ends the wait early
         * @throws InterruptedException when the thread is interrupted
         */
        void pause(long millis, CancelToken cancel) throws InterruptedException;
    }

    private final ChatProvider provider;
    private final ToolGateway tools;
    private final LongSupplier clock;
    private final Pause pause;

    /**
     * @param provider the model
     * @param tools the server's tools
     * @param clock milliseconds, for the turn's time budget
     */
    public LumenAgent(ChatProvider provider, ToolGateway tools, LongSupplier clock) {
        this(provider, tools, clock, Pause.SYSTEM);
    }

    /**
     * @param provider the model
     * @param tools the server's tools
     * @param clock milliseconds, for the turn's time budget
     * @param pause waits before a busy model is asked again
     */
    public LumenAgent(ChatProvider provider, ToolGateway tools, LongSupplier clock, Pause pause) {
        this.provider = Objects.requireNonNull(provider, "provider");
        this.tools = Objects.requireNonNull(tools, "tools");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.pause = Objects.requireNonNull(pause, "pause");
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
        int retries = 0;
        int reasks = 0;
        int nudges = 0;
        boolean mustCallTool = false;
        boolean applied = false;
        String note = "";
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
            messages.add(new ChatMessage.System(SystemPrompt.write(briefing) + (lastRound ? LAST_NOTE : note)));
            note = "";
            messages.addAll(conversation.messages());
            List<ChatProvider.ToolSpec> offered = lastRound ? List.of() : specs(catalog, briefing.offerUnavailable());
            // After an answer that said something was done when nothing was, the round must call a tool: a small model
            // told so in words still answered "I am now ordering the ship to follow it" (2026-10-25).
            ChatProvider.Request request = new ChatProvider.Request(messages, offered, MAX_REPLY_TOKENS,
                    mustCallTool && !offered.isEmpty());
            mustCallTool = false;
            ChatProvider.Reply reply = null;
            while (reply == null) {
                try {
                    reply = provider.complete(request, cancel);
                } catch (ProviderException failed) {
                    if (failed.kind() == ProviderException.Kind.CANCELLED || cancel.cancelled()) {
                        return finish(conversation, listener, AgentEvent.End.CANCELLED, rounds, calls);
                    }
                    long wait = retries < MAX_RETRIES ? waitBeforeRetry(failed) : -1;
                    long left = MAX_DURATION.toMillis() - (clock.getAsLong() - started);
                    if (wait < 0 || wait >= left) {
                        listener.accept(new AgentEvent.Failed(failed.kind(), failed.getMessage()));
                        return finish(conversation, listener, AgentEvent.End.FAILED, rounds, calls);
                    }
                    retries++;
                    listener.accept(new AgentEvent.Retrying(failed.kind(), wait, failed.getMessage()));
                    try {
                        pause.pause(wait, cancel);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return finish(conversation, listener, AgentEvent.End.CANCELLED, rounds, calls);
                    }
                    if (cancel.cancelled()) {
                        return finish(conversation, listener, AgentEvent.End.CANCELLED, rounds, calls);
                    }
                }
            }
            if (cancel.cancelled()) {
                // A reply that arrived as the order was cancelled is not kept, shown or carried out.
                return finish(conversation, listener, AgentEvent.End.CANCELLED, rounds, calls);
            }
            ChatMessage.Assistant answer = reply.message();
            if (answer.toolCalls().isEmpty() && !lastRound && reasks < MAX_REASKS
                    && namesATool(answer.text(), request.tools())) {
                // Not an answer: it is not kept, shown or spoken, and the round is asked again.
                reasks++;
                note = CALL_NOTE;
                continue;
            }
            if (answer.toolCalls().isEmpty() || lastRound) {
                // The last round was offered no tools, so whatever it asked for is ignored: it answers in words.
                String words = answer.text().strip();
                // With no tool run at all, any report of what the ship did is made up; after reads, only a report
                // that something was done is (the reading itself says "shields are raised").
                boolean unbacked = !applied && !words.isEmpty()
                        && (calls == 0 ? ActionClaims.claimsAnything(words) || ActionClaims.statesTheShip(words)
                                : ActionClaims.claimsAnAction(words));
                if (unbacked && !lastRound && nudges < MAX_CLAIM_NUDGES) {
                    // Not an answer either: it says the ship did what no command did. Not kept, shown or spoken.
                    nudges++;
                    note = CLAIM_NOTE;
                    mustCallTool = true;
                    continue;
                }
                AgentEvent.End end = !lastRound ? AgentEvent.End.ANSWERED
                        : outOfTime ? AgentEvent.End.TIME_LIMIT
                        : calls >= MAX_CALLS_PER_TURN ? AgentEvent.End.TOOL_LIMIT
                        : AgentEvent.End.ROUND_LIMIT;
                String text = unbacked ? NOTHING_SENT + " " + words
                        : !words.isEmpty() ? words
                        : end != AgentEvent.End.ANSWERED ? "I stopped before finishing that order; ask me to continue."
                        : applied ? "Done."
                        : NOTHING_SENT;
                conversation.append(new ChatMessage.Assistant(text, List.of()));
                listener.accept(new AgentEvent.Replied(text));
                listener.accept(new AgentEvent.Finished(end, rounds, calls));
                return end;
            }
            conversation.append(answer);
            int thisRound = 0;
            long freshAfter = Long.MIN_VALUE;
            boolean shipLeft = false;
            for (ToolCall call : answer.toolCalls()) {
                if (cancel.cancelled()) {
                    break;
                }
                String content;
                if (thisRound >= MAX_CALLS_PER_ROUND || calls >= MAX_CALLS_PER_TURN) {
                    content = result(LumenToolStatus.RATE_LIMITED, JsonValue.object().put("explanation",
                            "Not carried out: too many tool calls in one step. Ask again for the rest.").build()
                            .toJson());
                } else if (clock.getAsLong() - started > MAX_DURATION.toMillis()) {
                    // Checked before every call, not only every round: six slow tools are a minute and a half.
                    content = result(LumenToolStatus.RATE_LIMITED, JsonValue.object().put("explanation",
                            "Not carried out: this order ran out of time. Ask again for the rest.").build()
                            .toJson());
                } else {
                    thisRound++;
                    calls++;
                    listener.accept(new AgentEvent.ToolRequested(call.id(), call.name(), call.arguments()));
                    Carried carried = carry(briefing, catalog, call, cancel);
                    ToolGateway.Outcome outcome = carried.outcome();
                    listener.accept(new AgentEvent.ToolAnswered(call.id(), call.name(), outcome.status(),
                            outcome.body()));
                    content = result(outcome.status(), outcome.body());
                    if (action(catalog, call.name()) && (outcome.status() == LumenToolStatus.APPLIED
                            || outcome.status() == LumenToolStatus.OK)) {
                        applied = true;
                        // Calls are carried one after another, so the last action's answer is the newest.
                        freshAfter = carried.catalogVersion();
                    }
                    shipLeft |= outcome.status() == LumenToolStatus.WRONG_COMPUTER;
                }
                conversation.append(new ChatMessage.ToolResult(call.id(), call.name(), content));
            }
            if (shipLeft) {
                // ADR-0141 D4: the speaker is aboard another ship now; this order belonged to the last one.
                return finish(conversation, listener, AgentEvent.End.CANCELLED, rounds, calls);
            }
            if (freshAfter != Long.MIN_VALUE) {
                awaitFreshCatalog(briefing, freshAfter, cancel);
            }
        }
    }

    /**
     * A tool's answer, and the version of the catalog the client held the moment that answer was delivered.
     *
     * @param outcome the answer
     * @param catalogVersion the catalog's version then: any later catalog was sent after the call was decided
     */
    private record Carried(ToolGateway.Outcome outcome, long catalogVersion) {
    }

    /** Whether a tool is one that changes the ship, by what the catalog says it is. */
    private static boolean action(Briefing.Catalog catalog, String tool) {
        return catalog.tools().stream().anyMatch(entry -> entry.name().equals(tool)
                && entry.kind() == dev.voidcraft.model.computer.LumenToolKind.ACTION);
    }

    /**
     * Waits, briefly, for the catalog that follows an action: a console the action took changes which tools the
     * computer can use, and the next round must not be offered the catalog from before it (ADR-0141 D6; before, the
     * round after taking the Helm still listed the Helm's tools as unavailable, and models asked instead of acting).
     *
     * @param seen the catalog's version when the action's answer was delivered; only a newer one followed the action
     */
    private void awaitFreshCatalog(Briefing briefing, long seen, CancelToken cancel) {
        long until = clock.getAsLong() + FRESH_CATALOG_WAIT.toMillis();
        while (briefing.catalog().get().version() <= seen && clock.getAsLong() < until && !cancel.cancelled()) {
            try {
                pause.pause(50, cancel);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Whether words name one of the offered tools (every tool name holds an underscore, which words do not). */
    static boolean namesATool(String words, List<ChatProvider.ToolSpec> offered) {
        for (ChatProvider.ToolSpec tool : offered) {
            String name = tool.name();
            int at = name.indexOf('_') < 0 ? -1 : words.indexOf(name);
            while (at >= 0) {
                int end = at + name.length();
                boolean before = at == 0 || !isNameChar(words.charAt(at - 1));
                boolean after = end == words.length() || !isNameChar(words.charAt(end));
                if (before && after) {
                    return true;
                }
                at = words.indexOf(name, at + 1);
            }
        }
        return false;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** How long to wait before asking again after this failure, or -1 when it is not worth asking again. */
    static long waitBeforeRetry(ProviderException failed) {
        Duration fallback = switch (failed.kind()) {
            case RATE_LIMITED -> RATE_LIMIT_WAIT;
            case SERVER -> SERVER_WAIT;
            default -> null;
        };
        if (fallback == null) {
            return -1;
        }
        Duration wait = failed.retryAfter().orElse(fallback);
        return wait.isNegative() || wait.compareTo(MAX_RETRY_WAIT) > 0 ? -1 : wait.toMillis();
    }

    private AgentEvent.End finish(Conversation conversation, Consumer<AgentEvent> listener, AgentEvent.End end,
            int rounds, int calls) {
        conversation.closeUnfinishedTurn();
        listener.accept(new AgentEvent.Finished(end, rounds, calls));
        return end;
    }

    /** One tool call to the server, or a local answer for a tool the catalog does not name. */
    private Carried carry(Briefing briefing, Briefing.Catalog catalog, ToolCall call, CancelToken cancel) {
        boolean known = catalog.tools().stream().anyMatch(tool -> tool.name().equals(call.name()));
        if (!known) {
            return local(catalog, LumenToolStatus.UNKNOWN_TOOL, JsonValue.object().put("explanation",
                    "There is no tool named '" + call.name() + "'.").build().toJson());
        }
        // The deadline runs from the request, not from whenever the gateway returned it.
        long deadline = clock.getAsLong() + TOOL_TIMEOUT.toMillis();
        CompletableFuture<ToolGateway.Outcome> answer = tools.call(call.name(), call.arguments());
        // The catalog's version is read the moment the answer is delivered, on the thread that delivers it and before
        // that thread takes anything more from the server: a catalog it receives later was sent after the call was
        // decided. Reading it on this thread instead, after waking, could already see that later one.
        CompletableFuture<Carried> delivered = answer.thenApply(outcome -> new Carried(outcome,
                briefing.catalog().get().version()));
        cancel.onCancel(() -> answer.cancel(true));
        while (true) {
            try {
                return delivered.get(100, TimeUnit.MILLISECONDS);
            } catch (TimeoutException waiting) {
                if (cancel.cancelled()) {
                    return local(catalog, LumenToolStatus.TIMED_OUT, "{\"explanation\":\"Cancelled.\"}");
                }
                if (clock.getAsLong() > deadline) {
                    answer.cancel(true);
                    return local(catalog, LumenToolStatus.TIMED_OUT, JsonValue.object().put("explanation",
                            "The ship did not answer in time; its state is unknown, so read it before acting again.")
                            .build().toJson());
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return local(catalog, LumenToolStatus.TIMED_OUT, "{\"explanation\":\"Interrupted.\"}");
            } catch (ExecutionException | java.util.concurrent.CancellationException lost) {
                if (cancel.cancelled()) {
                    return local(catalog, LumenToolStatus.TIMED_OUT, "{\"explanation\":\"Cancelled.\"}");
                }
                return local(catalog, LumenToolStatus.UNAVAILABLE, JsonValue.object().put("explanation",
                        "The request could not reach the ship.").build().toJson());
            }
        }
    }

    /** An answer made here rather than by the ship. */
    private static Carried local(Briefing.Catalog catalog, LumenToolStatus status, String body) {
        return new Carried(new ToolGateway.Outcome(status, body), catalog.version());
    }

    /** The tools offered this round: every available one, and the others too when the briefing says so. */
    static List<ChatProvider.ToolSpec> specs(Briefing.Catalog catalog, boolean offerUnavailable) {
        List<ChatProvider.ToolSpec> specs = new ArrayList<>();
        int chars = 0;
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
            chars += tool.name().length() + description.length() + tool.parametersJson().length();
            if (chars > MAX_CATALOG_CHARS) {
                // A server's catalog goes to the player's model every round, at the player's cost: it is offered
                // only up to a size the real one fits in several times over.
                break;
            }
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
