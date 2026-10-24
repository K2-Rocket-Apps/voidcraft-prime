package dev.voidcraft.client.lumen.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.client.lumen.chat.ToolCall;
import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolStatus;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Lumen's agent loop against a scripted model and a fake ship (ADR-0136 D8): multi-step orders carried in order, every
 * answer fed back, a catalog read again each round, and every budget ending the turn in words.
 */
class LumenAgentTest {

    private static final ComputerView VIEW = new ComputerView(true, ComputerAvailability.OPERATIONAL, 1, 1, 1, 1000,
            42L, "Endeavour");

    private final List<ChatProvider.Request> asked = new ArrayList<>();
    private final List<String> carried = new ArrayList<>();
    private final List<AgentEvent> events = new ArrayList<>();
    private final AtomicLong clock = new AtomicLong();
    private Briefing.Catalog catalog = catalog(tool("sensor_contacts", true), tool("navigation_set_target", true),
            tool("autopilot_order", true), tool("weapons_fire", false));

    private static LumenToolEntry tool(String name, boolean available) {
        return new LumenToolEntry(name, "does " + name, LumenToolKind.ACTION, available,
                available ? "" : "needs WEAPONS: held at Tactical", "{\"type\":\"object\"}");
    }

    private static Briefing.Catalog catalog(LumenToolEntry... tools) {
        return new Briefing.Catalog(VIEW, "voidcraft:helm", List.of(tools), List.of(), 0L);
    }

    /** Every read is a catalog the server has just sent: a fixture whose ship answers at once. */
    private long reads;

    private Briefing briefing(boolean offerUnavailable) {
        return new Briefing(() -> new Briefing.Catalog(catalog.view(), catalog.seatRole(), catalog.tools(),
                catalog.consoles(), ++reads), Persona.DEFAULT, false, offerUnavailable);
    }

    /** A model that answers from a script, recording what it was asked. */
    private ChatProvider scripted(Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script) {
        return new ChatProvider() {
            @Override
            public Reply complete(Request request, CancelToken cancel) throws ProviderException {
                asked.add(request);
                clock.addAndGet(1_000);
                if (script.isEmpty()) {
                    throw new ProviderException(ProviderException.Kind.SERVER, "script ran out");
                }
                try {
                    return script.poll().apply(request);
                } catch (Thrown thrown) {
                    throw thrown.failure;
                }
            }

            @Override
            public String describe() {
                return "script";
            }

            @Override
            public boolean cloud() {
                return false;
            }
        };
    }

    private static Function<ChatProvider.Request, ChatProvider.Reply> calls(ToolCall... calls) {
        return request -> new ChatProvider.Reply(new ChatMessage.Assistant("", List.of(calls)), "tool_calls", 0, 0);
    }

    /** Carries a scripted provider failure out of a {@link Function}. */
    private static final class Thrown extends RuntimeException {

        private static final long serialVersionUID = 1L;

        final transient ProviderException failure;

        Thrown(ProviderException failure) {
            this.failure = failure;
        }
    }

    private static Function<ChatProvider.Request, ChatProvider.Reply> fails(ProviderException.Kind kind,
            Optional<Duration> retryAfter) {
        return request -> {
            throw new Thrown(new ProviderException(kind, kind + " from the script", retryAfter));
        };
    }

    private static Function<ChatProvider.Request, ChatProvider.Reply> says(String text) {
        return request -> new ChatProvider.Reply(new ChatMessage.Assistant(text, List.of()), "stop", 0, 0);
    }

    private static ToolCall call(String id, String name, String arguments) {
        return new ToolCall(id, name, arguments, Optional.empty());
    }

    private final ToolGateway ship = (tool, arguments) -> {
        carried.add(tool + " " + arguments);
        String body = tool.equals("sensor_contacts") ? "{\"contacts\":[{\"token\":417,\"class\":\"corvette\"}]}"
                : "{\"asked\":" + arguments + "}";
        return CompletableFuture.completedFuture(new ToolGateway.Outcome(
                tool.equals("sensor_contacts") ? LumenToolStatus.OK : LumenToolStatus.APPLIED, body));
    };

    private final List<Long> paused = new ArrayList<>();

    /** Waits on the fake clock, never the real one. */
    private final LumenAgent.Pause pause = (millis, cancel) -> {
        paused.add(millis);
        clock.addAndGet(millis);
    };

    private LumenAgent agent(Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script, ToolGateway tools) {
        return new LumenAgent(scripted(script), tools, clock::get, pause);
    }

    @Test
    @DisplayName("a per-minute rate limit in the middle of an order is waited out, and the order is finished")
    void rateLimitIsWaitedOut() {
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "sensor_contacts", "{}")),
                fails(ProviderException.Kind.RATE_LIMITED, Optional.of(Duration.ofSeconds(7))),
                calls(call("b", "navigation_set_target", "{\"contact\":417}")),
                fails(ProviderException.Kind.SERVER, Optional.empty()),
                says("Following the corvette.")));
        AgentEvent.End end = agent(script, ship).run(new Conversation(), "follow it", briefing(false), events::add,
                CancelToken.NONE);
        assertEquals(AgentEvent.End.ANSWERED, end);
        assertEquals(List.of(7_000L, LumenAgent.SERVER_WAIT.toMillis()), paused,
                "the provider's own wait, then the default for a server error");
        assertEquals(List.of("sensor_contacts {}", "navigation_set_target {\"contact\":417}"), carried,
                "nothing is carried twice");
        assertEquals(2, events.stream().filter(AgentEvent.Retrying.class::isInstance).count());
        assertTrue(asked.get(1).messages().equals(asked.get(2).messages()), "the same request is asked again");
    }

    @Test
    @DisplayName("a daily limit, a third failure and an auth failure each end the turn at once, with no wait")
    void notWorthAskingAgain() {
        // Gemini's free tier answered a spent daily limit with retryDelay 76094s (2026-10-24).
        AgentEvent.End daily = agent(new ArrayDeque<>(List.of(fails(ProviderException.Kind.RATE_LIMITED,
                Optional.of(Duration.ofSeconds(76_094))))), ship).run(new Conversation(), "scan", briefing(false),
                events::add, CancelToken.NONE);
        assertEquals(AgentEvent.End.FAILED, daily);
        assertTrue(paused.isEmpty());

        AgentEvent.End auth = agent(new ArrayDeque<>(List.of(fails(ProviderException.Kind.AUTH, Optional.empty()))),
                ship).run(new Conversation(), "scan", briefing(false), events::add, CancelToken.NONE);
        assertEquals(AgentEvent.End.FAILED, auth);
        assertTrue(paused.isEmpty());

        AgentEvent.End third = agent(new ArrayDeque<>(List.of(
                fails(ProviderException.Kind.SERVER, Optional.empty()),
                fails(ProviderException.Kind.SERVER, Optional.empty()),
                fails(ProviderException.Kind.SERVER, Optional.empty()),
                says("never reached"))), ship).run(new Conversation(), "scan", briefing(false), events::add,
                CancelToken.NONE);
        assertEquals(AgentEvent.End.FAILED, third);
        assertEquals(LumenAgent.MAX_RETRIES, paused.size());
    }

    @Test
    @DisplayName("an answer that names a tool instead of calling it is asked again once, and is never shown")
    void toolNamedNotCalled() {
        // Gemma 4 E2B on a CPU answered "Calling systems_overview for shields." with no tool call (2026-10-24).
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                says("Calling sensor_contacts for you."),
                calls(call("a", "sensor_contacts", "{}")),
                says("One corvette, token 417.")));
        Conversation conversation = new Conversation();
        AgentEvent.End end = agent(script, ship).run(conversation, "what's out there?", briefing(false),
                events::add, CancelToken.NONE);
        assertEquals(AgentEvent.End.ANSWERED, end);
        assertEquals(List.of("sensor_contacts {}"), carried);
        assertTrue(systemPrompt(asked.get(1)).endsWith(LumenAgent.CALL_NOTE), "the round is asked again with a note");
        assertFalse(systemPrompt(asked.get(2)).contains(LumenAgent.CALL_NOTE), "the note is for one round only");
        assertEquals(List.of("One corvette, token 417."), events.stream().filter(AgentEvent.Replied.class::isInstance)
                .map(event -> ((AgentEvent.Replied) event).text()).toList());
        assertTrue(conversation.messages().stream().noneMatch(message -> message instanceof ChatMessage.Assistant
                assistant && assistant.text().contains("Calling")), "the narration is not kept");

        events.clear();
        AgentEvent.End twice = agent(new ArrayDeque<>(List.of(says("Calling sensor_contacts."),
                says("Use sensor_contacts yourself."))), ship).run(new Conversation(), "scan", briefing(false),
                events::add, CancelToken.NONE);
        assertEquals(AgentEvent.End.ANSWERED, twice, "asked again once a turn, then the answer stands");
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.Replied replied
                && replied.text().equals("Use sensor_contacts yourself.")));

        List<ChatProvider.ToolSpec> offered = LumenAgent.specs(catalog, false);
        assertTrue(LumenAgent.namesATool("Calling sensor_contacts.", offered));
        assertFalse(LumenAgent.namesATool("The sensor contacts show one corvette.", offered));
        assertFalse(LumenAgent.namesATool("see sensor_contacts_old", offered), "only a whole name counts");
        assertFalse(LumenAgent.namesATool("weapons_fire is held at Tactical", offered), "an unoffered tool");
    }

    private static String systemPrompt(ChatProvider.Request request) {
        return ((ChatMessage.System) request.messages().get(0)).text();
    }

    @Test
    @DisplayName("cancelling during the wait ends the turn without asking again")
    void cancelDuringTheWait() {
        CancelToken cancel = new CancelToken();
        LumenAgent agent = new LumenAgent(scripted(new ArrayDeque<>(List.of(
                fails(ProviderException.Kind.RATE_LIMITED, Optional.empty()), says("never reached")))), ship,
                clock::get, (millis, token) -> cancel.cancel());
        AgentEvent.End end = agent.run(new Conversation(), "scan", briefing(false), events::add, cancel);
        assertEquals(AgentEvent.End.CANCELLED, end);
        assertEquals(1, asked.size());
    }

    @Test
    @DisplayName("'follow that ship' is carried as three ordered calls, each answer fed back, ending in words")
    void followThatShip() {
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "sensor_contacts", "{}")),
                calls(call("b", "navigation_set_target", "{\"contact\":417}"),
                        call("c", "autopilot_order", "{\"mode\":\"follow\"}")),
                says("Following the corvette at sixty metres.")));
        Conversation conversation = new Conversation();
        AgentEvent.End end = agent(script, ship).run(conversation, "Follow that ship", briefing(false),
                events::add, CancelToken.NONE);
        assertEquals(AgentEvent.End.ANSWERED, end);
        assertEquals(List.of("sensor_contacts {}", "navigation_set_target {\"contact\":417}",
                "autopilot_order {\"mode\":\"follow\"}"), carried);
        ChatProvider.Request third = asked.get(2);
        ChatMessage lastResult = third.messages().get(third.messages().size() - 1);
        assertTrue(lastResult instanceof ChatMessage.ToolResult result && result.callId().equals("c")
                && result.content().startsWith("{\"status\":\"APPLIED\""), "the answers reached the model in order");
        assertTrue(third.messages().get(0) instanceof ChatMessage.System, "every request starts with the system");
        assertEquals(7, conversation.size(), "user, call, result, two calls, two results, then the answer");
        assertTrue(events.get(events.size() - 1) instanceof AgentEvent.Finished finished
                && finished.toolCalls() == 3 && finished.rounds() == 3);
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.Replied replied
                && replied.text().startsWith("Following")));
    }

    @Test
    @DisplayName("a tool the catalog does not name is answered locally and never sent to the ship")
    void unknownTool() {
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "self_destruct", "{}")), says("I can't do that.")));
        agent(script, ship).run(new Conversation(), "blow it up", briefing(false), events::add, CancelToken.NONE);
        assertTrue(carried.isEmpty());
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.ToolAnswered answered
                && answered.status() == LumenToolStatus.UNKNOWN_TOOL));
    }

    @Test
    @DisplayName("a small local model is offered only what it can use; a cloud model everything, marked")
    void toolOffers() {
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(says("ok")));
        agent(script, ship).run(new Conversation(), "hi", briefing(false), events::add, CancelToken.NONE);
        assertEquals(3, asked.get(0).tools().size());
        assertTrue(asked.get(0).messages().get(0) instanceof ChatMessage.System system
                && system.text().contains("weapons_fire: needs WEAPONS"), "the prompt still says why");
        asked.clear();
        script.add(says("ok"));
        agent(script, ship).run(new Conversation(), "hi", briefing(true), events::add, CancelToken.NONE);
        assertEquals(4, asked.get(0).tools().size());
        assertTrue(asked.get(0).tools().get(3).description().startsWith("[Unavailable now: needs WEAPONS"));
    }

    @Test
    @DisplayName("the catalog is read again every round: a console taken in round one offers its tools in round two")
    void catalogRefresh() {
        catalog = catalog(tool("computer_take_control", true), tool("autopilot_order", false));
        ToolGateway taking = (tool, arguments) -> {
            carried.add(tool);
            if (tool.equals("computer_take_control")) {
                catalog = catalog(tool("computer_take_control", true), tool("autopilot_order", true));
            }
            return CompletableFuture.completedFuture(new ToolGateway.Outcome(LumenToolStatus.APPLIED, "{}"));
        };
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "computer_take_control", "{\"console\":\"helm\"}")),
                calls(call("b", "autopilot_order", "{\"mode\":\"hold\"}")), says("Holding station.")));
        agent(script, taking).run(new Conversation(), "hold here", briefing(false), events::add, CancelToken.NONE);
        assertEquals(1, asked.get(0).tools().size());
        assertEquals(2, asked.get(1).tools().size(), "round two was offered the Helm's tool");
        assertEquals(List.of("computer_take_control", "autopilot_order"), carried);
    }

    @Test
    @DisplayName("the round after an applied order waits for the catalog the server sends next, as it really arrives")
    void waitsForTheNextCatalog() {
        // ADR-0140 D6: the server's catalog arrives a tick or more after the order's answer. Before, the next round was
        // planned on the old catalog, which still called the Helm's tools unavailable, and live models asked instead.
        catalog = catalog(tool("autopilot_order", true), tool("helm_set_throttle", false));
        long[] arrives = {Long.MAX_VALUE};
        long[] version = {1};
        Briefing.Catalog after = catalog(tool("autopilot_order", true), tool("helm_set_throttle", true));
        ToolGateway ordering = (tool, arguments) -> {
            carried.add(tool);
            arrives[0] = clock.get() + 300;
            return CompletableFuture.completedFuture(new ToolGateway.Outcome(LumenToolStatus.APPLIED, "{}"));
        };
        Briefing briefing = new Briefing(() -> {
            if (clock.get() >= arrives[0]) {
                arrives[0] = Long.MAX_VALUE;
                version[0]++;
                catalog = after;
            }
            return new Briefing.Catalog(catalog.view(), catalog.seatRole(), catalog.tools(), catalog.consoles(),
                    version[0]);
        }, Persona.DEFAULT, false, false);
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "autopilot_order", "{\"mode\":\"hold\"}")),
                calls(call("b", "helm_set_throttle", "{\"percent\":0}")), says("Holding, engines at rest.")));
        agent(script, ordering).run(new Conversation(), "hold here and stop the engines", briefing, events::add,
                CancelToken.NONE);
        assertEquals(1, asked.get(0).tools().size());
        assertEquals(2, asked.get(1).tools().size(), "round two was planned on the catalog that followed the order");
        long waited = paused.stream().mapToLong(Long::longValue).sum();
        assertTrue(waited >= 300 && waited < LumenAgent.FRESH_CATALOG_WAIT.toMillis(), "waited " + waited);
    }

    @Test
    @DisplayName("an answer that the order was meant for the ship the speaker left ends the turn there")
    void wrongComputerEndsTheTurn() {
        ToolGateway left = (tool, arguments) -> CompletableFuture.completedFuture(
                new ToolGateway.Outcome(LumenToolStatus.WRONG_COMPUTER, "{}"));
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "autopilot_order", "{\"mode\":\"hold\"}")), says("never asked")));
        AgentEvent.End end = agent(script, left).run(new Conversation(), "hold", briefing(false), events::add,
                CancelToken.NONE);
        assertEquals(AgentEvent.End.CANCELLED, end);
        assertEquals(1, asked.size(), "the model is not asked again about a ship the speaker left");
    }

    @Test
    @DisplayName("too many calls in one round are refused by name, and the turn's last round has no tools")
    void callBudgets() {
        List<ToolCall> many = new ArrayList<>();
        for (int i = 0; i < LumenAgent.MAX_CALLS_PER_ROUND + 2; i++) {
            many.add(call("c" + i, "sensor_contacts", "{}"));
        }
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>();
        for (int round = 0; round < 5; round++) {
            script.add(calls(many.toArray(new ToolCall[0])));
        }
        script.add(says("I scanned as much as I could."));
        AgentEvent.End end = agent(script, ship).run(new Conversation(), "scan everything", briefing(false),
                events::add, CancelToken.NONE);
        assertEquals(AgentEvent.End.TOOL_LIMIT, end);
        assertEquals(LumenAgent.MAX_CALLS_PER_TURN, carried.size());
        ChatProvider.Request last = asked.get(asked.size() - 1);
        assertTrue(last.tools().isEmpty(), "the last round is asked to answer in words");
        assertTrue(asked.get(0).messages().size() > 0);
        long refused = asked.get(1).messages().stream().filter(message -> message instanceof ChatMessage.ToolResult r
                && r.content().contains("RATE_LIMITED")).count();
        assertEquals(2, refused, "the two over the round's cap were answered, not dropped");
    }

    @Test
    @DisplayName("a model that never stops calling tools is ended at the round limit, in words")
    void roundLimit() {
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>();
        for (int round = 0; round < LumenAgent.MAX_ROUNDS + 2; round++) {
            script.add(request -> request.tools().isEmpty()
                    ? new ChatProvider.Reply(new ChatMessage.Assistant("", List.of()), "stop", 0, 0)
                    : new ChatProvider.Reply(new ChatMessage.Assistant("", List.of(call("x" + asked.size(),
                            "sensor_contacts", "{}"))), "tool_calls", 0, 0));
        }
        Conversation conversation = new Conversation();
        AgentEvent.End end = agent(script, ship).run(conversation, "loop", briefing(false), events::add,
                CancelToken.NONE);
        assertEquals(AgentEvent.End.ROUND_LIMIT, end);
        assertEquals(LumenAgent.MAX_ROUNDS, asked.size());
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.Replied replied
                && replied.text().contains("stopped")), "an empty last answer still tells the player");
        assertTrue(conversation.messages().get(conversation.size() - 1) instanceof ChatMessage.Assistant a
                && a.toolCalls().isEmpty(), "the conversation ends closed");
    }

    @Test
    @DisplayName("a failing model is reported by kind and leaves no unanswered calls behind")
    void failure() {
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "sensor_contacts", "{}"))));
        Conversation conversation = new Conversation();
        AgentEvent.End end = agent(script, ship).run(conversation, "scan", briefing(false), events::add,
                CancelToken.NONE);
        assertEquals(AgentEvent.End.FAILED, end);
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.Failed failed
                && failed.kind() == ProviderException.Kind.SERVER));
        assertEquals(1, conversation.size(), "only the player's words remain");
        assertTrue(conversation.messages().get(0) instanceof ChatMessage.User);
    }

    @Test
    @DisplayName("cancelling while a tool waits ends the turn at once")
    void cancelWhileWaiting() {
        CancelToken cancel = new CancelToken();
        ToolGateway slow = (tool, arguments) -> {
            carried.add(tool);
            cancel.cancel();
            return new CompletableFuture<>();
        };
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "sensor_contacts", "{}"), call("b", "autopilot_order", "{}")), says("never")));
        AgentEvent.End end = agent(script, slow).run(new Conversation(), "go", briefing(false), events::add, cancel);
        assertEquals(AgentEvent.End.CANCELLED, end);
        assertEquals(List.of("sensor_contacts"), carried, "the second call was never sent");
        assertEquals(1, asked.size());
    }

    @Test
    @DisplayName("a tool the ship never answers times out with an explanation the model can act on")
    void toolTimeout() {
        ToolGateway silent = (tool, arguments) -> {
            clock.addAndGet(LumenAgent.TOOL_TIMEOUT.toMillis() + 1);
            return new CompletableFuture<>();
        };
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "sensor_contacts", "{}")), says("The ship did not answer.")));
        agent(script, silent).run(new Conversation(), "scan", briefing(false), events::add, CancelToken.NONE);
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.ToolAnswered answered
                && answered.status() == LumenToolStatus.TIMED_OUT && answered.body().contains("read it")));
    }

    @Test
    @DisplayName("a long tool answer is cut to a bounded, still valid JSON object")
    void boundedResults() {
        String huge = "{\"rows\":\"" + "x".repeat(20_000) + "\"}";
        String result = LumenAgent.result(LumenToolStatus.OK, huge);
        assertTrue(result.length() <= LumenAgent.MAX_RESULT_CHARS + 100);
        assertTrue(result.startsWith("{\"status\":\"OK\",\"truncated\":true"));
        assertFalse(LumenAgent.result(LumenToolStatus.OK, "not json").contains("truncated"));
    }
}
