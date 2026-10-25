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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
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
        // ADR-0141 D6: the server's catalog arrives a tick or more after the order's answer. Before, the next round was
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
    @DisplayName("a catalog received before the action's answer, even after the call, never stands for the one after")
    void aCatalogFromBeforeTheAnswerDoesNotCount() {
        // Review of ADR-0141 D6: every submit asks for a catalog first, and its reply arrives while the model is still
        // thinking. The wait took that reply for the catalog after the order (0 ms), and round two, offered the same
        // one tool, could not see the Helm's.
        Briefing.Catalog after = catalog(tool("autopilot_order", true), tool("helm_set_throttle", true));
        catalog = catalog(tool("autopilot_order", true), tool("helm_set_throttle", false));
        long[] version = {1};
        long[] arrives = {Long.MAX_VALUE};
        Briefing briefing = new Briefing(() -> {
            if (clock.get() >= arrives[0]) {
                arrives[0] = Long.MAX_VALUE;
                version[0]++;
                catalog = after;
            }
            return new Briefing.Catalog(catalog.view(), catalog.seatRole(), catalog.tools(), catalog.consoles(),
                    version[0]);
        }, Persona.DEFAULT, false, false);
        Function<ChatProvider.Request, ChatProvider.Reply> thinking = request -> {
            version[0]++; // the reply to the request the submit made, from before the order
            return calls(call("a", "autopilot_order", "{\"mode\":\"hold\"}")).apply(request);
        };
        ToolGateway ordering = (tool, arguments) -> {
            carried.add(tool);
            version[0]++; // one more from before the order was decided, received while the call was out
            arrives[0] = clock.get() + 300; // the one asked for after the answer
            return CompletableFuture.completedFuture(new ToolGateway.Outcome(LumenToolStatus.APPLIED, "{}"));
        };
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(thinking,
                calls(call("b", "helm_set_throttle", "{\"percent\":0}")), says("Holding, engines at rest.")));
        agent(script, ordering).run(new Conversation(), "hold here and stop the engines", briefing, events::add,
                CancelToken.NONE);
        assertEquals(1, asked.get(0).tools().size());
        assertEquals(2, asked.get(1).tools().size(), "round two was planned on the catalog sent after the answer");
        long waited = paused.stream().mapToLong(Long::longValue).sum();
        assertTrue(waited >= 300 && waited < LumenAgent.FRESH_CATALOG_WAIT.toMillis(), "waited " + waited);
        assertEquals(List.of("autopilot_order", "helm_set_throttle"), carried);
    }

    @Test
    @DisplayName("a catalog received straight after the action's answer counts, however late the agent's thread wakes")
    void aCatalogStraightAfterTheAnswerCounts() throws Exception {
        // As LumenClient delivers them, on its own thread: the answer, and at once the catalog the server sent after
        // it. Read on the agent's thread once it woke, the version could already be that catalog's, and the wait would
        // then run its whole 1.5 s for one that never comes.
        AtomicReference<Briefing.Catalog> current = new AtomicReference<>(new Briefing.Catalog(VIEW, "voidcraft:helm",
                List.of(tool("autopilot_order", true), tool("helm_set_throttle", false)), List.of(), 1L));
        Briefing.Catalog after = new Briefing.Catalog(VIEW, "voidcraft:helm",
                List.of(tool("autopilot_order", true), tool("helm_set_throttle", true)), List.of(), 2L);
        CountDownLatch delivered = new CountDownLatch(1);
        List<Thread> client = new ArrayList<>();
        ToolGateway ordering = (tool, arguments) -> {
            carried.add(tool);
            CompletableFuture<ToolGateway.Outcome> answer = new CompletableFuture<>();
            Thread thread = new Thread(() -> {
                long deadline = System.nanoTime() + 10_000_000_000L;
                while (answer.getNumberOfDependents() == 0 && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                answer.complete(new ToolGateway.Outcome(LumenToolStatus.APPLIED, "{}"));
                current.set(after);
                delivered.countDown();
            }, "lumen-test-client");
            client.add(thread);
            thread.start();
            return answer;
        };
        LumenAgent.Pause waiting = (millis, cancel) -> {
            paused.add(millis);
            clock.addAndGet(millis);
            delivered.await(10, TimeUnit.SECONDS);
        };
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "autopilot_order", "{\"mode\":\"hold\"}")), says("Holding station.")));
        new LumenAgent(scripted(script), ordering, clock::get, waiting).run(new Conversation(), "hold here",
                new Briefing(current::get, Persona.DEFAULT, false, false), events::add, CancelToken.NONE);
        for (Thread thread : client) {
            thread.join(10_000);
        }
        assertEquals(2, asked.get(1).tools().size(), "round two was planned on the catalog after the answer");
        long waited = paused.stream().mapToLong(Long::longValue).sum();
        assertTrue(waited <= 50, "no long wait for a catalog already received: " + waited);
    }

    @Test
    @DisplayName("a model reply that arrives as the order is cancelled is not kept, shown or carried out")
    void aReplyAfterCancelIsDropped() {
        CancelToken cancel = new CancelToken();
        Function<ChatProvider.Request, ChatProvider.Reply> late = request -> {
            cancel.cancel();
            return calls(call("a", "autopilot_order", "{\"mode\":\"hold\"}")).apply(request);
        };
        Conversation conversation = new Conversation();
        AgentEvent.End end = agent(new ArrayDeque<>(List.of(late)), ship).run(conversation, "hold here",
                briefing(false), events::add, cancel);
        assertEquals(AgentEvent.End.CANCELLED, end);
        assertTrue(carried.isEmpty(), "its tool calls are not carried");
        assertEquals(1, conversation.size(), "only the player's words remain");

        events.clear();
        CancelToken words = new CancelToken();
        Function<ChatProvider.Request, ChatProvider.Reply> lateWords = request -> {
            words.cancel();
            return says("Holding here.").apply(request);
        };
        assertEquals(AgentEvent.End.CANCELLED, agent(new ArrayDeque<>(List.of(lateWords)), ship).run(conversation,
                "hold here", briefing(false), events::add, words));
        assertTrue(events.stream().noneMatch(AgentEvent.Replied.class::isInstance), "its words are not shown");
    }

    private static LumenToolEntry read(String name) {
        return new LumenToolEntry(name, "reads " + name, LumenToolKind.READ, true, "", "{\"type\":\"object\"}");
    }

    private List<String> replies() {
        return events.stream().filter(AgentEvent.Replied.class::isInstance)
                .map(event -> ((AgentEvent.Replied) event).text()).toList();
    }

    @Test
    @DisplayName("an answer that says the ship did what no tool did is asked again, unseen, and the tools are called")
    void anUnbackedClaimIsAskedAgain() {
        // The local Gemma 4 E4B, 2026-10-24: this answer, with no tool call at all, and the autopilot still off.
        catalog = catalog(tool("shields_power", true), tool("autopilot_order", true), read("systems_overview"));
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                says("Shield integrity is not currently available for assessment. Shields are being raised."
                        + " Autopilot is holding station."),
                calls(call("a", "shields_power", "{\"on\":true}"), call("b", "autopilot_order", "{\"mode\":\"hold\"}")),
                says("Shields are up. Holding station.")));
        Conversation conversation = new Conversation();
        AgentEvent.End end = agent(script, ship).run(conversation, "Raise the shields and hold station here.",
                briefing(false), events::add, CancelToken.NONE);
        assertEquals(AgentEvent.End.ANSWERED, end);
        assertEquals(List.of("shields_power {\"on\":true}", "autopilot_order {\"mode\":\"hold\"}"), carried);
        assertTrue(systemPrompt(asked.get(1)).endsWith(LumenAgent.CLAIM_NOTE), "asked again, told nothing was sent");
        assertFalse(systemPrompt(asked.get(2)).contains(LumenAgent.CLAIM_NOTE), "the note is for one round only");
        assertFalse(asked.get(0).mustCallTool(), "a first round may answer in words");
        assertTrue(asked.get(1).mustCallTool(), "the round after an unbacked claim must call a tool");
        assertFalse(asked.get(2).mustCallTool(), "and only that round");
        assertEquals(List.of("Shields are up. Holding station."), replies());
        assertTrue(conversation.messages().stream().noneMatch(message -> message instanceof ChatMessage.Assistant
                assistant && assistant.text().contains("being raised")), "the made-up answer is not kept");
    }

    @Test
    @DisplayName("after reading only the sensors, 'has been designated' is asked again; the order is then carried out")
    void aClaimAfterOnlyAReadIsAskedAgain() {
        // The same model, the same day: it read the sensors, then said it had set the target and the autopilot.
        catalog = catalog(read("sensor_contacts"), tool("navigation_set_target", true),
                tool("autopilot_order", true));
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                calls(call("a", "sensor_contacts", "{}")),
                says("The contact designated as the drone has been designated as the navigation target. Autopilot is"
                        + " now set to follow the drone."),
                calls(call("b", "navigation_set_target", "{\"contact\":417}"),
                        call("c", "autopilot_order", "{\"mode\":\"follow\"}")),
                says("Following the drone.")));
        agent(script, ship).run(new Conversation(), "Follow the drone.", briefing(false), events::add,
                CancelToken.NONE);
        assertEquals(List.of("sensor_contacts {}", "navigation_set_target {\"contact\":417}",
                "autopilot_order {\"mode\":\"follow\"}"), carried);
        assertTrue(systemPrompt(asked.get(2)).endsWith(LumenAgent.CLAIM_NOTE));
        assertEquals(List.of("Following the drone."), replies());
    }

    @Test
    @DisplayName("a claim made again after the note is shown only after 'No command was sent.'")
    void aClaimMadeTwiceIsMarked() {
        Deque<Function<ChatProvider.Request, ChatProvider.Reply>> script = new ArrayDeque<>(List.of(
                says("Autopilot is now set to follow the drone."),
                says("The drone has been designated as the navigation target.")));
        Conversation conversation = new Conversation();
        AgentEvent.End end = agent(script, ship).run(conversation, "follow the drone", briefing(false), events::add,
                CancelToken.NONE);
        assertEquals(AgentEvent.End.ANSWERED, end);
        assertTrue(carried.isEmpty());
        assertEquals(2, asked.size(), "asked again once a turn, then the answer stands, marked");
        String shown = LumenAgent.NOTHING_SENT + " The drone has been designated as the navigation target.";
        assertEquals(List.of(shown), replies());
        assertTrue(conversation.messages().get(conversation.size() - 1) instanceof ChatMessage.Assistant assistant
                && assistant.text().equals(shown), "the next turn's model reads that nothing was sent, too");
    }

    @Test
    @DisplayName("a reading after a read tool, small talk and a refusal are answers, and are never asked again")
    void plainAnswersAreNotAskedAgain() {
        catalog = catalog(read("systems_overview"), tool("shields_power", false));
        agent(new ArrayDeque<>(List.of(calls(call("a", "systems_overview", "{}")),
                says("All shields are raised and at full charge."))), ship).run(new Conversation(),
                "how are the shields?", briefing(false), events::add, CancelToken.NONE);
        assertEquals(2, asked.size());
        assertEquals(List.of("All shields are raised and at full charge."), replies());

        for (String plain : List.of("You're welcome.", "Hello. What can I do for you?",
                "I cannot raise shields: Ana has the Tactical console.")) {
            asked.clear();
            events.clear();
            agent(new ArrayDeque<>(List.of(says(plain))), ship).run(new Conversation(), "thanks", briefing(false),
                    events::add, CancelToken.NONE);
            assertEquals(1, asked.size(), plain);
            assertEquals(List.of(plain), replies());
        }

        events.clear();
        agent(new ArrayDeque<>(List.of(says(""))), ship).run(new Conversation(), "hm", briefing(false), events::add,
                CancelToken.NONE);
        assertEquals(List.of(LumenAgent.NOTHING_SENT), replies(), "an empty answer is never \"Done.\" for nothing");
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
