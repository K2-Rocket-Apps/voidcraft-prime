package dev.voidcraft.application.computer;

import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenRequest;
import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.computer.ToolSchema;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * The ship computer's server half (ADR-0136): one registry of tools, one gate in front of all of them, and the
 * bookkeeping that turns an accepted command into the answer the station pipeline gives a tick later.
 *
 * <p><b>The gate</b>, in order, for every call: the server's switch, the caller's rate, the tool's existence, the
 * caller's ship, that ship's computer, the caller's seat, a domain the tool needs, the arguments' JSON and schema, the
 * caller's pending actions. Only then does a tool run, and a tool still decides nothing a key press would not: an
 * action is one envelope under the caller's own session, decided by stages 5 to 10 (D4).
 *
 * <p><b>Bounds.</b> Per player: {@value #CALLS_PER_SECOND} calls a second and {@value #CALLS_PER_MINUTE} a minute,
 * {@value #MAX_PENDING_PER_ACTOR} actions waiting, one catalog a second. An action not drained within
 * {@value #PENDING_TIMEOUT_TICKS} ticks is answered {@link LumenToolStatus#TIMED_OUT}. Status is recomputed for
 * subscribers every {@value #STATUS_INTERVAL_TICKS} ticks and sent only when it changes. Nothing is allocated for an
 * actor the transport has not authenticated, and every per-actor map is emptied when the player leaves.
 */
@CalledOn(ThreadRole.GAME)
public final class LumenService {

    /** Calls a player may make in one second. */
    public static final int CALLS_PER_SECOND = 8;
    /** Calls a player may make in one minute. */
    public static final int CALLS_PER_MINUTE = 120;
    /** Actions one player may have waiting on the pipeline. */
    public static final int MAX_PENDING_PER_ACTOR = 4;
    /** How long an accepted action may wait for its answer. */
    public static final int PENDING_TIMEOUT_TICKS = 40;
    /** How often subscribers' computer status is recomputed. */
    public static final int STATUS_INTERVAL_TICKS = 10;
    /** The most tools one registry holds. */
    public static final int MAX_TOOLS = LumenReply.MAX_TOOLS;
    /** The most players subscribed to status at once. */
    public static final int MAX_SUBSCRIBERS = 512;

    private static final int SECOND = 20;
    private static final int MINUTE = 1_200;

    private final LumenCallers callers;
    private final LumenOutbound outbound;
    private final StationPermissions permissions;
    private final BooleanSupplier enabled;
    private BiConsumer<String, RuntimeException> failures = (tool, failure) -> { };
    private final Map<String, ComputerTool> tools = new LinkedHashMap<>();
    private final Map<ActorKey, Rate> rates = new LinkedHashMap<>();
    private final Map<PendingKey, Pending> pending = new LinkedHashMap<>();
    private final Map<ActorKey, ComputerView> subscribers = new LinkedHashMap<>();
    private long lastStatusTick = Long.MIN_VALUE;
    private ComputerLinks links;

    /**
     * @param callers who is asking, from server state
     * @param outbound the transport back to players
     * @param permissions the server's role table, to say which station holds a domain
     * @param enabled whether the server's operator allows Lumen
     */
    public LumenService(LumenCallers callers, LumenOutbound outbound, StationPermissions permissions,
            BooleanSupplier enabled) {
        this.callers = Objects.requireNonNull(callers, "callers");
        this.outbound = Objects.requireNonNull(outbound, "outbound");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.enabled = Objects.requireNonNull(enabled, "enabled");
    }

    /**
     * Where a tool that throws is reported; the composition root logs it. The caller is told only that it failed.
     *
     * @param sink receives the tool's name and what it threw
     * @return this service
     */
    public LumenService reportFailuresTo(BiConsumer<String, RuntimeException> sink) {
        this.failures = Objects.requireNonNull(sink, "sink");
        return this;
    }

    /**
     * Answers link requests with the server's shipboard links (ADR-0137 D5), once, at composition; a player whose link
     * the watchdog closes is told so. Without it every link request is answered {@code DISABLED}.
     *
     * @param composed the links
     * @return this service
     */
    public LumenService useLinks(ComputerLinks composed) {
        this.links = Objects.requireNonNull(composed, "composed");
        composed.onClosed((link, why) -> outbound.send(link.actor(), new LumenReply.LinkState(false, why.name())));
        return this;
    }

    /**
     * Adds a tool. Names are unique; the registry is open, so a later system adds a tool rather than a special case.
     *
     * @param tool the tool
     * @return this service
     */
    public LumenService register(ComputerTool tool) {
        Objects.requireNonNull(tool, "tool");
        String name = tool.descriptor().name();
        if (tools.containsKey(name)) {
            throw new IllegalArgumentException("a tool named " + name + " is already registered");
        }
        if (tools.size() >= MAX_TOOLS) {
            throw new IllegalStateException("the tool registry is full");
        }
        tools.put(name, tool);
        return this;
    }

    /**
     * The registered tools' descriptors, in registration order.
     *
     * @return the descriptors
     */
    public List<LumenToolDescriptor> descriptors() {
        return tools.values().stream().map(ComputerTool::descriptor).toList();
    }

    /**
     * Handles one decoded request from an authenticated player.
     *
     * @param actor the transport's authenticated player
     * @param request the request
     * @param tick the server tick
     */
    public void handle(ActorKey actor, LumenRequest request, TickStamp tick) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(tick, "tick");
        if (request instanceof LumenRequest.Subscribe subscribe) {
            subscribe(actor, subscribe.on());
        } else if (request instanceof LumenRequest.Catalog catalog) {
            catalog(actor, catalog.requestId(), tick);
        } else if (request instanceof LumenRequest.Call call) {
            LumenToolResult result = call(actor, call, tick);
            if (result != null) {
                outbound.send(actor, result(call.requestId(), call.tool(), result));
            }
        } else if (request instanceof LumenRequest.Cancel cancel) {
            // The command is already in the pipeline and is still decided; only its answer is no longer wanted. It
            // counts against the caller's pending cap until it drains or times out, so cancelling cannot lift the cap.
            pending.replaceAll((key, waiting) -> waiting.actor.equals(actor) && waiting.requestId == cancel.requestId()
                    ? waiting.cancelled() : waiting);
        } else if (request instanceof LumenRequest.Link link) {
            outbound.send(actor, link(actor, link.open(), tick));
        }
    }

    /** Opens or closes a player's link; every answer says whether one is held now. */
    private LumenReply.LinkState link(ActorKey actor, boolean open, TickStamp tick) {
        if (links == null || !enabled.getAsBoolean()) {
            return new LumenReply.LinkState(false, ComputerLinks.Outcome.DISABLED.name());
        }
        if (!rateOf(actor).admit(tick.tick())) {
            return new LumenReply.LinkState(links.linkOf(actor).isPresent(), LumenToolStatus.RATE_LIMITED.name());
        }
        if (!open) {
            links.close(actor, tick, ComputerLinks.Outcome.CLOSED_BY_PLAYER);
            return new LumenReply.LinkState(false, ComputerLinks.Outcome.CLOSED_BY_PLAYER.name());
        }
        ComputerLinks.Opened opened = links.open(actor, tick);
        String word = opened.fault().map(code -> "REFUSED_" + code.name()).orElse(opened.outcome().name());
        return new LumenReply.LinkState(opened.outcome() == ComputerLinks.Outcome.OPEN, word);
    }

    /**
     * Answers every action whose acknowledgement drained this tick.
     *
     * @param drained the station pipeline's drained acknowledgements
     * @param tick the server tick
     */
    public void observeDrain(List<CommandAcknowledgement> drained, TickStamp tick) {
        Objects.requireNonNull(drained, "drained");
        if (pending.isEmpty()) {
            return;
        }
        for (CommandAcknowledgement ack : drained) {
            Pending waiting = pending.remove(new PendingKey(ack.session(), ack.sequence()));
            if (waiting == null || waiting.unwanted()) {
                continue;
            }
            outbound.send(waiting.actor, result(waiting.requestId, waiting.tool, outcome(ack, waiting.asked)));
        }
    }

    /**
     * Times out stale actions and tells subscribers when their computer's status changes.
     *
     * @param tick the server tick
     */
    public void tick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        if (!pending.isEmpty()) {
            List<Pending> stale = new ArrayList<>();
            pending.values().removeIf(waiting -> {
                if (tick.tick() - waiting.startedTick >= PENDING_TIMEOUT_TICKS) {
                    stale.add(waiting);
                    return true;
                }
                return false;
            });
            for (Pending waiting : stale) {
                if (waiting.unwanted()) {
                    continue;
                }
                outbound.send(waiting.actor, result(waiting.requestId, waiting.tool, new LumenToolResult(
                        LumenToolStatus.TIMED_OUT, JsonValue.object().put("asked", waiting.asked)
                        .put("explanation", "The ship accepted the command but gave no answer in time; read the"
                                + " system's status to see whether it took effect.").build())));
            }
        }
        if (subscribers.isEmpty()
                || lastStatusTick != Long.MIN_VALUE && tick.tick() - lastStatusTick < STATUS_INTERVAL_TICKS) {
            return;
        }
        lastStatusTick = tick.tick();
        for (Map.Entry<ActorKey, ComputerView> entry : subscribers.entrySet()) {
            ComputerView now = view(callers.resolve(entry.getKey()));
            if (!now.equals(entry.getValue())) {
                entry.setValue(now);
                outbound.send(entry.getKey(), new LumenReply.Status(now));
            }
        }
    }

    /**
     * Forgets everything kept for a player who left.
     *
     * @param actor the player
     */
    public void disconnect(ActorKey actor) {
        rates.remove(actor);
        subscribers.remove(actor);
        pending.values().removeIf(waiting -> waiting.actor.equals(actor));
    }

    /**
     * How many actions are waiting, for diagnostics and tests.
     *
     * @return the count
     */
    public int pendingCount() {
        return pending.size();
    }

    /**
     * Sends a shipwide announcement to everyone a ship carries (ADR-0136 D9). The text must already be cleaned.
     *
     * @param caller who is announcing
     * @param text what to announce
     * @return how many players it reached
     */
    public int announce(LumenCaller caller, String text) {
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(text, "text");
        if (caller.ship().isEmpty()) {
            return 0;
        }
        int reached = 0;
        LumenReply.Announcement announcement = new LumenReply.Announcement(caller.name(), text);
        for (ActorKey crew : callers.aboard(caller.ship().orElseThrow())) {
            if (outbound.send(crew, announcement)) {
                reached++;
            }
        }
        return reached;
    }

    // -----------------------------------------------------------------

    private void subscribe(ActorKey actor, boolean on) {
        if (!on) {
            subscribers.remove(actor);
            return;
        }
        if (!subscribers.containsKey(actor) && subscribers.size() >= MAX_SUBSCRIBERS) {
            return;
        }
        ComputerView view = view(callers.resolve(actor));
        subscribers.put(actor, view);
        outbound.send(actor, new LumenReply.Status(view));
    }

    private void catalog(ActorKey actor, int requestId, TickStamp tick) {
        Rate rate = rateOf(actor);
        if (rate.lastCatalogTick != Long.MIN_VALUE && tick.tick() - rate.lastCatalogTick < SECOND) {
            return;
        }
        rate.lastCatalogTick = tick.tick();
        LumenCaller caller = callers.resolve(actor);
        ComputerView view = view(caller);
        List<LumenToolEntry> entries = new ArrayList<>(tools.size());
        for (ComputerTool tool : tools.values()) {
            LumenToolDescriptor descriptor = tool.descriptor();
            Optional<String> blocked = blocked(caller, descriptor);
            entries.add(new LumenToolEntry(descriptor.name(), descriptor.description(), descriptor.kind(),
                    blocked.isEmpty(), blocked.orElse(""), descriptor.parameters().toJson()));
        }
        String role = caller.seat().map(seat -> seat.role().id()).orElse("");
        outbound.send(actor, new LumenReply.Catalog(requestId, view, role, entries));
    }

    /** The whole gate; null when the call is now pending on the pipeline. */
    private LumenToolResult call(ActorKey actor, LumenRequest.Call call, TickStamp tick) {
        if (!enabled.getAsBoolean()) {
            return LumenToolResult.of(LumenToolStatus.DISABLED, LumenExplanations.of(ComputerAvailability.DISABLED));
        }
        if (!rateOf(actor).admit(tick.tick())) {
            return LumenToolResult.of(LumenToolStatus.RATE_LIMITED,
                    "Too many computer requests at once; wait a moment and ask again.");
        }
        ComputerTool tool = tools.get(call.tool());
        if (tool == null) {
            return LumenToolResult.of(LumenToolStatus.UNKNOWN_TOOL, "There is no tool named '" + call.tool()
                    + "'. Ask for the catalog to see what exists.");
        }
        LumenToolDescriptor descriptor = tool.descriptor();
        LumenCaller caller = callers.resolve(actor);
        if (caller.ship().isEmpty()) {
            return LumenToolResult.of(LumenToolStatus.NOT_ABOARD,
                    "You are not aboard a ship, so there is no ship's computer to ask.");
        }
        if (!caller.computer().availability().operational()) {
            return new LumenToolResult(LumenToolStatus.COMPUTER_OFFLINE, JsonValue.object()
                    .put("availability", caller.computer().availability().name())
                    .put("explanation", LumenExplanations.of(caller.computer().availability())).build());
        }
        Optional<String> blocked = blocked(caller, descriptor);
        if (blocked.isPresent()) {
            return LumenToolResult.of(LumenToolStatus.UNAVAILABLE, blocked.get());
        }
        JsonValue.Obj arguments;
        try {
            String text = call.argumentsJson().isBlank() ? "{}" : call.argumentsJson();
            arguments = JsonParser.parseObject(text, JsonParser.Limits.ARGUMENTS);
        } catch (JsonParser.JsonFormatException malformed) {
            return LumenToolResult.of(LumenToolStatus.INVALID_ARGUMENTS,
                    "The arguments are not one valid JSON object: " + malformed.getMessage());
        }
        Optional<String> violation = ToolSchema.violation(descriptor.parameters(), arguments);
        if (violation.isPresent()) {
            return LumenToolResult.of(LumenToolStatus.INVALID_ARGUMENTS, violation.get());
        }
        if (descriptor.kind() == LumenToolKind.ACTION && pendingOf(actor) >= MAX_PENDING_PER_ACTOR) {
            return LumenToolResult.of(LumenToolStatus.RATE_LIMITED,
                    "Earlier commands are still waiting for the ship's answer; wait for them first.");
        }
        ToolReply reply;
        try {
            reply = tool.invoke(caller, arguments, tick);
        } catch (RuntimeException failed) {
            failures.accept(descriptor.name(), failed);
            return LumenToolResult.of(LumenToolStatus.REFUSED, "That tool failed on the server; nothing was changed"
                    + " by it beyond what the station pipeline had already accepted.");
        }
        if (reply instanceof ToolReply.Pending waiting) {
            pending.put(new PendingKey(waiting.session(), waiting.sequence()),
                    new Pending(actor, call.requestId(), descriptor.name(), tick.tick(), waiting.asked(), false));
            return null;
        }
        return bounded(((ToolReply.Done) reply).result());
    }

    private Optional<String> blocked(LumenCaller caller, LumenToolDescriptor descriptor) {
        if (descriptor.requiresSeat() && caller.seat().isEmpty()) {
            String needs = descriptor.anyOf().isEmpty() ? "" : " This " + LumenExplanations.needs(permissions,
                    descriptor.anyOf()) + ".";
            return Optional.of("You are not seated at a station, so the computer has no station's authority to act"
                    + " or read with." + needs);
        }
        if (!descriptor.anyOf().isEmpty()
                && Collections.disjoint(caller.domains(), descriptor.anyOf())) {
            String at = caller.seat().map(seat -> " Your station (" + seat.role().id() + ") holds "
                    + names(caller.domains()) + ".").orElse("");
            return Optional.of("This " + LumenExplanations.needs(permissions, descriptor.anyOf()) + "." + at);
        }
        return Optional.empty();
    }

    private static String names(java.util.Set<CommandDomain> domains) {
        return domains.isEmpty() ? "nothing" : String.join(", ", domains.stream().map(Enum::name).sorted().toList());
    }

    private static ComputerView view(LumenCaller caller) {
        return caller.ship().isEmpty() ? ComputerView.NOT_ABOARD : ComputerView.of(caller.computer());
    }

    private int pendingOf(ActorKey actor) {
        int count = 0;
        for (Pending waiting : pending.values()) {
            if (waiting.actor.equals(actor)) {
                count++;
            }
        }
        return count;
    }

    private Rate rateOf(ActorKey actor) {
        return rates.computeIfAbsent(actor, ignored -> new Rate());
    }

    private static LumenToolResult outcome(CommandAcknowledgement ack, JsonValue.Obj asked) {
        if (ack.status() == CommandStatus.APPLIED) {
            return new LumenToolResult(LumenToolStatus.APPLIED, JsonValue.object()
                    .put("asked", asked)
                    .put("command", ack.kind().id())
                    .put("explanation", "The ship applied the command. Effects that take time (a course, a beam, an"
                            + " engagement) are reported by the matching status tool.").build());
        }
        StationFaultCode reason = ack.reason().orElse(StationFaultCode.COMPONENT_UNAVAILABLE);
        return new LumenToolResult(LumenToolStatus.REFUSED, JsonValue.object()
                .put("asked", asked)
                .put("command", ack.kind().id())
                .put("reason", reason.name())
                .put("explanation", LumenExplanations.of(reason)).build());
    }

    private static LumenToolResult bounded(LumenToolResult result) {
        if (result.body().toJson().length() <= LumenToolResult.MAX_BODY_CHARS) {
            return result;
        }
        return LumenToolResult.of(result.status(), "The answer was too large to send whole; ask for a narrower"
                + " section or a smaller limit.");
    }

    private static LumenReply.Result result(int requestId, String tool, LumenToolResult result) {
        return new LumenReply.Result(requestId, tool, result.status(), result.body().toJson());
    }

    private record PendingKey(SessionKey session, long sequence) {
    }

    private record Pending(ActorKey actor, int requestId, String tool, long startedTick, JsonValue.Obj asked,
            boolean unwanted) {

        Pending cancelled() {
            return new Pending(actor, requestId, tool, startedTick, asked, true);
        }
    }

    /** Two fixed windows: a second and a minute. */
    private static final class Rate {
        private long secondStart = Long.MIN_VALUE;
        private int secondCount;
        private long minuteStart = Long.MIN_VALUE;
        private int minuteCount;
        private long lastCatalogTick = Long.MIN_VALUE;

        boolean admit(long tick) {
            if (secondStart == Long.MIN_VALUE || tick - secondStart >= SECOND) {
                secondStart = tick;
                secondCount = 0;
            }
            if (minuteStart == Long.MIN_VALUE || tick - minuteStart >= MINUTE) {
                minuteStart = tick;
                minuteCount = 0;
            }
            if (secondCount >= CALLS_PER_SECOND || minuteCount >= CALLS_PER_MINUTE) {
                return false;
            }
            secondCount++;
            minuteCount++;
            return true;
        }
    }
}
