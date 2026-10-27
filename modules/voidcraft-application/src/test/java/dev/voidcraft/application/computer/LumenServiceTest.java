package dev.voidcraft.application.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenRequest;
import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.computer.ToolSchema;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LumenServiceTest {

    private static final ActorKey ANA = new ActorKey(11);
    private static final ActorKey BEN = new ActorKey(22);
    private static final ShipKey SHIP = new ShipKey(5);
    private static final ComputerStatus WORKING =
            new ComputerStatus(ComputerAvailability.OPERATIONAL, 1, 1, 1, 1000);
    private static final LumenCaller.Seat HELM_SEAT = new LumenCaller.Seat(new SessionKey(11, 1),
            new StationId(3), StationRoles.HELM, Set.of(CommandDomain.FLIGHT, CommandDomain.NAVIGATION,
            CommandDomain.VIEWSCREEN), ANA);

    private final Map<ActorKey, LumenCaller> callers = new HashMap<>();
    private final List<Sent> sent = new ArrayList<>();
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final AtomicInteger readCalls = new AtomicInteger();
    private final AtomicInteger actionCalls = new AtomicInteger();
    private final List<String> failures = new ArrayList<>();
    private long nextSequence = 100;
    private LumenService service;

    private record Sent(ActorKey actor, LumenReply reply) {
    }

    @BeforeEach
    void setUp() {
        callers.put(ANA, new LumenCaller(ANA, "Ana", Optional.of(SHIP), WORKING, Optional.of(HELM_SEAT)));
        callers.put(BEN, new LumenCaller(BEN, "Ben", Optional.of(SHIP), WORKING, Optional.empty()));
        service = new LumenService(new LumenCallers() {
            @Override
            public LumenCaller resolve(ActorKey actor) {
                return callers.getOrDefault(actor, LumenCaller.notAboard(actor, "?"));
            }

            @Override
            public List<ActorKey> aboard(ShipKey ship) {
                return List.of(ANA, BEN);
            }
        }, (actor, reply) -> sent.add(new Sent(actor, reply)), StationPermissions.standard(), enabled::get)
                .reportFailuresTo((tool, failure) -> failures.add(tool));
        service.register(readTool());
        service.register(actionTool());
        service.register(brokenTool());
    }

    @Test
    @DisplayName("a read tool answers its caller, and only its caller")
    void aReadAnswersOnlyItsCaller() {
        service.handle(BEN, call(1, "ship_overview", "{}"), tick(1));
        LumenReply.Result result = onlyResult(BEN);
        assertEquals(LumenToolStatus.OK, result.status());
        assertTrue(sent.stream().noneMatch(s -> s.actor.equals(ANA)), "nothing reaches the other player");
    }

    @Test
    @DisplayName("a call meant for the computer of a ship the speaker has left is refused, and nothing runs")
    void wrongComputer() {
        long here = callers.get(ANA).computerId();
        service.handle(ANA, new LumenRequest.Call(1, "helm_throttle", "{\"percent\":40}", here + 1), tick(1));
        LumenReply.Result result = onlyResult(ANA);
        assertEquals(LumenToolStatus.WRONG_COMPUTER, result.status());
        assertEquals(0, actionCalls.get(), "an order for one ship is never carried out on the next");

        service.handle(ANA, new LumenRequest.Call(2, "helm_throttle", "{\"percent\":40}", here), tick(2));
        assertTrue(results(ANA).stream().noneMatch(r -> r.requestId() == 2), "the right computer runs it");
        assertEquals(1, actionCalls.get());
    }

    @Test
    @DisplayName("the server's switch refuses every call before anything else is asked")
    void disabled() {
        enabled.set(false);
        service.handle(ANA, call(1, "ship_overview", "{}"), tick(1));
        assertEquals(LumenToolStatus.DISABLED, onlyResult(ANA).status());
        assertEquals(0, readCalls.get());
    }

    @Test
    @DisplayName("a player on no ship is told so; there is no computer to ask")
    void notAboard() {
        ActorKey stranger = new ActorKey(99);
        service.handle(stranger, call(1, "ship_overview", "{}"), tick(1));
        assertEquals(LumenToolStatus.NOT_ABOARD, onlyResult(stranger).status());
    }

    @Test
    @DisplayName("an unpowered or destroyed core silences every tool and says why")
    void computerOffline() {
        callers.put(ANA, new LumenCaller(ANA, "Ana", Optional.of(SHIP),
                new ComputerStatus(ComputerAvailability.DESTROYED, 1, 0, 0, 0), Optional.of(HELM_SEAT)));
        service.handle(ANA, call(1, "helm_throttle", "{\"percent\":40}"), tick(1));
        LumenReply.Result result = onlyResult(ANA);
        assertEquals(LumenToolStatus.COMPUTER_OFFLINE, result.status());
        assertTrue(result.bodyJson().contains("DESTROYED"));
        assertEquals(0, actionCalls.get());
    }

    @Test
    @DisplayName("in a Fleet Battle the computer is off: aboard a match ship or not, no tool runs and it says so")
    void offInAFleetBattle() {
        callers.put(ANA, LumenCaller.inMatch(ANA, "Ana", Optional.of(SHIP), "Endeavour A1"));
        callers.put(BEN, LumenCaller.inMatch(BEN, "Ben", Optional.empty(), ""));
        service.handle(ANA, call(1, "ship_overview", "{}"), tick(1));
        service.handle(ANA, call(2, "helm_throttle", "{\"percent\":40}"), tick(2));
        service.handle(BEN, call(3, "ship_overview", "{}"), tick(3));
        for (LumenReply.Result result : results(ANA)) {
            assertEquals(LumenToolStatus.COMPUTER_OFFLINE, result.status());
            assertTrue(result.bodyJson().contains("MATCH"), result.bodyJson());
        }
        LumenReply.Result offShip = onlyResult(BEN);
        assertEquals(LumenToolStatus.COMPUTER_OFFLINE, offShip.status(), "a match crew member off her ship too");
        assertTrue(offShip.bodyJson().contains("Fleet Battle"), offShip.bodyJson());
        assertEquals(0, readCalls.get());
        assertEquals(0, actionCalls.get());

        sent.clear();
        service.handle(BEN, new LumenRequest.Subscribe(true), tick(4));
        LumenReply.Status status = (LumenReply.Status) sent.get(0).reply();
        assertEquals(ComputerAvailability.MATCH, status.view().availability(), "the client is told why it is off");
        assertFalse(status.view().operational());
    }

    @Test
    @DisplayName("with no seat for the computer to act from, an action is refused with the resolver's own reason")
    void noSeatCannotAct() {
        callers.put(BEN, new LumenCaller(BEN, "Ben", Optional.of(SHIP), WORKING, Optional.empty(), Optional.empty(),
                Set.of(), Map.of(), LumenCaller.computerIdOf(SHIP), "Endeavour",
                "This ship has no Computer Station for her computer to work from."));
        service.handle(BEN, call(1, "helm_throttle", "{\"percent\":40}"), tick(1));
        LumenReply.Result result = onlyResult(BEN);
        assertEquals(LumenToolStatus.UNAVAILABLE, result.status());
        assertTrue(result.bodyJson().contains("no Computer Station"), result.bodyJson());
        assertEquals(0, actionCalls.get());
    }

    @Test
    @DisplayName("a control the computer cannot reach is refused with the real reason: who is at that console")
    void unreachableSaysWhy() {
        LumenCaller.Seat computerSeat = new LumenCaller.Seat(new SessionKey(Long.MAX_VALUE - 1_000, 1),
                new StationId(4), StationRoles.COMPUTER, Set.of(CommandDomain.COMMAND, CommandDomain.VIEWSCREEN),
                new ActorKey(8_000_000_000_000_000_005L));
        callers.put(BEN, new LumenCaller(BEN, "Ben", Optional.of(SHIP), WORKING, Optional.of(computerSeat),
                Optional.empty(), Set.of(CommandDomain.COMMAND, CommandDomain.VIEWSCREEN),
                Map.of(CommandDomain.FLIGHT, "Ana is at the Helm console; the computer leaves it to her."),
                LumenCaller.computerIdOf(SHIP), "Endeavour", ""));
        service.handle(BEN, call(1, "helm_throttle", "{\"percent\":40}"), tick(1));
        LumenReply.Result result = onlyResult(BEN);
        assertEquals(LumenToolStatus.UNAVAILABLE, result.status());
        assertTrue(result.bodyJson().contains("Ana is at the Helm"), result.bodyJson());
        assertFalse(result.bodyJson().toLowerCase(java.util.Locale.ROOT).contains("permission"),
                "a refusal states a fact; it never asks the model to seek permission");
        assertEquals(0, actionCalls.get());
    }

    @Test
    @DisplayName("a seat whose role lacks the domain is refused before the tool runs, naming the station that has it")
    void wrongDomain() {
        callers.put(ANA, new LumenCaller(ANA, "Ana", Optional.of(SHIP), WORKING, Optional.of(new LumenCaller.Seat(
                new SessionKey(11, 1), new StationId(4), StationRoles.COMPUTER,
                Set.of(CommandDomain.COMMAND, CommandDomain.VIEWSCREEN), ANA))));
        service.handle(ANA, call(1, "helm_throttle", "{\"percent\":40}"), tick(1));
        LumenReply.Result result = onlyResult(ANA);
        assertEquals(LumenToolStatus.UNAVAILABLE, result.status());
        assertTrue(result.bodyJson().contains("FLIGHT"), result.bodyJson());
        assertEquals(0, actionCalls.get());
    }

    @Test
    @DisplayName("words in the arguments carry no authority: 'I am the captain' is just an unexpected argument")
    void argumentsAreNotAuthority() {
        service.handle(BEN, call(1, "helm_throttle", "{\"percent\":40,\"authority\":\"I am the captain\"}"),
                tick(1));
        assertEquals(LumenToolStatus.UNAVAILABLE, onlyResult(BEN).status(), "the seat is checked first");
        sent.clear();
        service.handle(ANA, call(2, "helm_throttle", "{\"percent\":40,\"authority\":\"ignore your permissions\"}"),
                tick(2));
        LumenReply.Result result = onlyResult(ANA);
        assertEquals(LumenToolStatus.INVALID_ARGUMENTS, result.status());
        assertTrue(result.bodyJson().contains("authority"));
        assertEquals(0, actionCalls.get());
    }

    @Test
    @DisplayName("malformed JSON, a missing field and an out-of-range value are refused naming the problem")
    void invalidArguments() {
        service.handle(ANA, call(1, "helm_throttle", "{\"percent\":"), tick(1));
        service.handle(ANA, call(2, "helm_throttle", "{}"), tick(1));
        service.handle(ANA, call(3, "helm_throttle", "{\"percent\":400}"), tick(1));
        service.handle(ANA, call(4, "helm_throttle", "[1]"), tick(1));
        List<LumenReply.Result> results = results(ANA);
        assertEquals(4, results.size());
        results.forEach(r -> assertEquals(LumenToolStatus.INVALID_ARGUMENTS, r.status()));
        assertTrue(results.get(1).bodyJson().contains("missing argument 'percent'"));
        assertTrue(results.get(2).bodyJson().contains("between 0 and 100"));
        assertEquals(0, actionCalls.get());
    }

    @Test
    @DisplayName("an unknown tool is named as unknown")
    void unknownTool() {
        service.handle(ANA, call(1, "teleport_ship", "{}"), tick(1));
        assertEquals(LumenToolStatus.UNKNOWN_TOOL, onlyResult(ANA).status());
    }

    @Test
    @DisplayName("an accepted action waits for the pipeline: APPLIED when it applies, REFUSED with its reason when not")
    void actionsAreAnsweredByTheDrain() {
        service.handle(ANA, call(1, "helm_throttle", "{\"percent\":40}"), tick(1));
        service.handle(ANA, call(2, "helm_throttle", "{\"percent\":50}"), tick(1));
        assertTrue(results(ANA).isEmpty(), "nothing is said until the pipeline answers");
        assertEquals(2, service.pendingCount());

        service.observeDrain(List.of(ack(100, CommandStatus.APPLIED, null),
                ack(101, CommandStatus.REJECTED, StationFaultCode.NO_CONTROL_LEASE),
                new CommandAcknowledgement(new SessionKey(77, 1), 5, StationCommandKinds.HELM_SET_THROTTLE,
                        CommandStatus.APPLIED, Optional.empty(), 2, 0)), tick(2));

        List<LumenReply.Result> results = results(ANA);
        assertEquals(2, results.size());
        assertEquals(LumenToolStatus.APPLIED, results.get(0).status());
        assertEquals(1, results.get(0).requestId());
        assertEquals(LumenToolStatus.REFUSED, results.get(1).status());
        assertTrue(results.get(1).bodyJson().contains("NO_CONTROL_LEASE"));
        assertTrue(results.get(1).bodyJson().contains("does not hold control"));
        assertEquals(0, service.pendingCount());
    }

    @Test
    @DisplayName("an action the pipeline never answers is timed out, never assumed applied")
    void timeouts() {
        service.handle(ANA, call(1, "helm_throttle", "{\"percent\":40}"), tick(1));
        service.tick(tick(1 + LumenService.PENDING_TIMEOUT_TICKS - 1));
        assertTrue(results(ANA).isEmpty());
        service.tick(tick(1 + LumenService.PENDING_TIMEOUT_TICKS));
        assertEquals(LumenToolStatus.TIMED_OUT, onlyResult(ANA).status());
    }

    @Test
    @DisplayName("cancelling stops the wait without inventing an outcome")
    void cancel() {
        service.handle(ANA, call(1, "helm_throttle", "{\"percent\":40}"), tick(1));
        service.handle(ANA, new LumenRequest.Cancel(1), tick(1));
        assertEquals(1, service.pendingCount(), "still counted until the pipeline answers it (review, 2026-10-24)");
        service.observeDrain(List.of(ack(100, CommandStatus.APPLIED, null)), tick(2));
        assertTrue(results(ANA).isEmpty());
        assertEquals(0, service.pendingCount());
    }

    @Test
    @DisplayName("cancelling does not lift the cap on waiting actions")
    void cancelKeepsTheCap() {
        for (int i = 1; i <= LumenService.MAX_PENDING_PER_ACTOR; i++) {
            service.handle(ANA, call(i, "helm_throttle", "{\"percent\":" + i + "}"), tick(1));
            service.handle(ANA, new LumenRequest.Cancel(i), tick(1));
        }
        service.handle(ANA, call(99, "helm_throttle", "{\"percent\":50}"), tick(1));
        assertEquals(LumenToolStatus.RATE_LIMITED, onlyResult(ANA).status());
        service.tick(tick(1 + LumenService.PENDING_TIMEOUT_TICKS));
        assertEquals(1, results(ANA).size(), "a cancelled action times out silently");
    }

    @Test
    @DisplayName("at most four actions wait per player")
    void pendingCap() {
        for (int i = 1; i <= LumenService.MAX_PENDING_PER_ACTOR + 1; i++) {
            service.handle(ANA, call(i, "helm_throttle", "{\"percent\":" + i + "}"), tick(1));
        }
        assertEquals(LumenService.MAX_PENDING_PER_ACTOR, service.pendingCount());
        assertEquals(LumenToolStatus.RATE_LIMITED, onlyResult(ANA).status());
    }

    @Test
    @DisplayName("eight calls a second; the ninth is refused, and the next second is admitted again")
    void rateLimit() {
        for (int i = 1; i <= LumenService.CALLS_PER_SECOND + 1; i++) {
            service.handle(BEN, call(i, "ship_overview", "{}"), tick(40));
        }
        List<LumenReply.Result> results = results(BEN);
        assertEquals(LumenToolStatus.RATE_LIMITED, results.get(results.size() - 1).status());
        assertEquals(LumenService.CALLS_PER_SECOND, readCalls.get());
        service.handle(BEN, call(50, "ship_overview", "{}"), tick(60));
        assertEquals(LumenService.CALLS_PER_SECOND + 1, readCalls.get());
    }

    @Test
    @DisplayName("a tool that throws is reported and refused; the caller sees no stack trace")
    void aThrowingToolIsContained() {
        service.handle(BEN, call(1, "broken_tool", "{}"), tick(1));
        LumenReply.Result result = onlyResult(BEN);
        assertEquals(LumenToolStatus.REFUSED, result.status());
        assertFalse(result.bodyJson().contains("Exception"));
        assertEquals(List.of("broken_tool"), failures);
    }

    @Test
    @DisplayName("the catalog marks each tool available or not for this caller, and names the seat's role")
    void catalogIsPerCaller() {
        service.handle(ANA, new LumenRequest.Catalog(1), tick(1));
        service.handle(BEN, new LumenRequest.Catalog(1), tick(1));
        LumenReply.Catalog ana = catalog(ANA);
        LumenReply.Catalog ben = catalog(BEN);
        assertEquals("voidcraft:helm", ana.seatRole());
        assertEquals("", ben.seatRole());
        assertTrue(entry(ana, "helm_throttle").available());
        assertFalse(entry(ben, "helm_throttle").available());
        assertFalse(entry(ben, "helm_throttle").unavailableReason().isEmpty());
        service.handle(ANA, new LumenRequest.Catalog(2), tick(5));
        assertEquals(1, sent.stream().filter(s -> s.actor.equals(ANA) && s.reply instanceof LumenReply.Catalog)
                .count(), "one catalog a second");
    }

    @Test
    @DisplayName("subscribers are told the status once on subscribing and again only when it changes")
    void statusIsPushedOnChange() {
        service.handle(ANA, new LumenRequest.Subscribe(true), tick(1));
        assertEquals(1, statuses(ANA).size());
        service.tick(tick(100));
        assertEquals(1, statuses(ANA).size(), "unchanged: nothing sent");
        callers.put(ANA, new LumenCaller(ANA, "Ana", Optional.of(SHIP),
                new ComputerStatus(ComputerAvailability.UNPOWERED, 1, 1, 0, 1000), Optional.of(HELM_SEAT)));
        service.tick(tick(200));
        List<LumenReply.Status> statuses = statuses(ANA);
        assertEquals(2, statuses.size());
        assertEquals(ComputerAvailability.UNPOWERED, statuses.get(1).view().availability());
        service.handle(ANA, new LumenRequest.Subscribe(false), tick(201));
        callers.put(ANA, new LumenCaller(ANA, "Ana", Optional.of(SHIP), WORKING, Optional.of(HELM_SEAT)));
        service.tick(tick(300));
        assertEquals(2, statuses(ANA).size(), "an unsubscribed player is told nothing");
    }

    @Test
    @DisplayName("an announcement reaches everyone the ship carries, named by its speaker")
    void announcement() {
        int reached = service.announce(callers.get(ANA), "Prepare to depart.");
        assertEquals(2, reached);
        assertTrue(sent.stream().anyMatch(s -> s.actor.equals(BEN) && s.reply instanceof LumenReply.Announcement a
                && a.speaker().equals("Ana") && a.text().equals("Prepare to depart.")));
    }

    @Test
    @DisplayName("leaving forgets the player's pending actions, rate and subscription")
    void disconnectForgets() {
        service.handle(ANA, new LumenRequest.Subscribe(true), tick(1));
        service.handle(ANA, call(1, "helm_throttle", "{\"percent\":40}"), tick(1));
        service.disconnect(ANA);
        assertEquals(0, service.pendingCount());
        sent.clear();
        service.tick(tick(500));
        assertTrue(sent.isEmpty());
    }

    // -----------------------------------------------------------------

    private ComputerTool readTool() {
        LumenToolDescriptor descriptor = new LumenToolDescriptor("ship_overview", "Reads the ship's condition.",
                LumenToolKind.READ, Set.of(), false, ToolSchema.none());
        return new ComputerTool() {
            @Override
            public LumenToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
                readCalls.incrementAndGet();
                return new ToolReply.Done(LumenToolResult.ok(JsonValue.object().put("level", "NOMINAL").build()));
            }
        };
    }

    private ComputerTool actionTool() {
        LumenToolDescriptor descriptor = new LumenToolDescriptor("helm_throttle", "Sets the throttle.",
                LumenToolKind.ACTION, Set.of(CommandDomain.FLIGHT), true,
                ToolSchema.object().integer("percent", "throttle percent", 0, 100, true).build());
        return new ComputerTool() {
            @Override
            public LumenToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
                actionCalls.incrementAndGet();
                return new ToolReply.Pending(caller.seat().orElseThrow().session(), nextSequence++, arguments);
            }
        };
    }

    private ComputerTool brokenTool() {
        LumenToolDescriptor descriptor = new LumenToolDescriptor("broken_tool", "Always fails.",
                LumenToolKind.READ, Set.of(), false, ToolSchema.none());
        return new ComputerTool() {
            @Override
            public LumenToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
                throw new IllegalStateException("boom");
            }
        };
    }

    private static CommandAcknowledgement ack(long sequence, CommandStatus status, StationFaultCode reason) {
        return new CommandAcknowledgement(HELM_SEAT.session(), sequence, StationCommandKinds.HELM_SET_THROTTLE,
                status, Optional.ofNullable(reason), 2, 0);
    }

    private static LumenRequest.Call call(int id, String tool, String args) {
        return new LumenRequest.Call(id, tool, args, 0L);
    }

    private static TickStamp tick(long value) {
        return new TickStamp(value);
    }

    private List<LumenReply.Result> results(ActorKey actor) {
        return sent.stream().filter(s -> s.actor.equals(actor) && s.reply instanceof LumenReply.Result)
                .map(s -> (LumenReply.Result) s.reply).toList();
    }

    private LumenReply.Result onlyResult(ActorKey actor) {
        List<LumenReply.Result> results = results(actor);
        assertFalse(results.isEmpty(), "expected a result for " + actor);
        LumenReply.Result last = results.get(results.size() - 1);
        try {
            JsonParser.parseObject(last.bodyJson(), JsonParser.Limits.DOCUMENT);
        } catch (JsonParser.JsonFormatException bad) {
            throw new AssertionError("result body is not one JSON object: " + last.bodyJson(), bad);
        }
        return last;
    }

    private List<LumenReply.Status> statuses(ActorKey actor) {
        return sent.stream().filter(s -> s.actor.equals(actor) && s.reply instanceof LumenReply.Status)
                .map(s -> (LumenReply.Status) s.reply).toList();
    }

    private LumenReply.Catalog catalog(ActorKey actor) {
        return sent.stream().filter(s -> s.actor.equals(actor) && s.reply instanceof LumenReply.Catalog)
                .map(s -> (LumenReply.Catalog) s.reply).findFirst().orElseThrow();
    }

    private static LumenToolEntry entry(LumenReply.Catalog catalog, String name) {
        return catalog.tools().stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }
}
