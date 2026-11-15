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
 * The ship computer's server half (ADR-0136, ADR-0141): one registry of tools, one gate in front of all of them, and
 * the bookkeeping that turns an accepted command into the answer the station pipeline gives a tick later.
 *
 * <p><b>The gate</b>, in order, for every call: the server's switch, the caller's rate, the tool's existence, the
 * caller's ship, that the call is meant for that ship's computer, that computer, a seat for it to act from, a domain
 * the tool needs, the arguments' JSON and schema, the caller's pending actions. Only then does a tool run, and a tool
 * still decides nothing a key press would not: an action is one envelope under the ship computer's seat (or the
 * speaker's own), decided by stages 5 to 10.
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

    /** The one argument that names a contact by a seat's own token (ADR-0141 D5). */
    private static final String CONTACT_TOKEN = "contact_token";
    private static final int SECOND = 20;
    private static final int MINUTE = 1_200;

    private final LumenCallers callers;
    private final LumenOutbound outbound;
    private final StationPermissions permissions;
    private final BooleanSupplier enabled;
    private BiConsumer<String, RuntimeException> failures = (tool, failure) -> { };
    private ActionLog actions = (caller, tool, arguments) -> { };
    private final Map<String, ComputerTool> tools = new LinkedHashMap<>();
    private final Map<ActorKey, Rate> rates = new LinkedHashMap<>();
    private final Map<PendingKey, Pending> pending = new LinkedHashMap<>();
    private final Map<ActorKey, ComputerView> subscribers = new LinkedHashMap<>();
    // The sensor picture each speaker last read from: a contact token means something only in the picture it came from.
    private final Map<ActorKey, SessionKey> pictures = new LinkedHashMap<>();
    private long lastStatusTick = Long.MIN_VALUE;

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
     * Where every action order is reported as it is carried out, for the record of who ordered what: the composition
     * root logs it. A command a ship computer's seat submits is journaled under the ship's actor, not the speaker's.
     *
     * @param sink receives the speaker, the tool and its arguments
     * @return this service
     */
    public LumenService reportActionsTo(ActionLog sink) {
        this.actions = Objects.requireNonNull(sink, "sink");
        return this;
    }

    /** Who gave which order to a ship's computer. */
    @FunctionalInterface
    public interface ActionLog {

        /**
         * @param caller who gave it, aboard which ship
         * @param tool the action tool
         * @param arguments what was asked
         */
        void ordered(LumenCaller caller, String tool, JsonValue.Obj arguments);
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
        }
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
            outbound.send(waiting.actor, result(waiting.requestId, waiting.tool, outcome(ack, waiting.asked,
                    waiting.note)));
        }
    }

    /**
     * Times out stale actions and tells subscribers when their computer's status changes.
     *
     * @param tick the server tick
     */
    public void tick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        for (ActorKey owed : List.copyOf(rates.keySet())) {
            Rate rate = rates.get(owed);
            if (rate.owedCatalog > 0 && tick.tick() - rate.lastCatalogTick >= SECOND) {
                catalog(owed, rate.owedCatalog, tick);
            }
        }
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
        pictures.remove(actor);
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
            // Answered when the second is up rather than dropped: a client that asked straight after an order took a
            // console must still be told, or its next round is planned on the catalog from before it (ADR-0141 D6).
            rate.owedCatalog = requestId;
            return;
        }
        rate.owedCatalog = 0;
        rate.lastCatalogTick = tick.tick();
        if (enabled.getAsBoolean()) {
            callers.prepare(actor, tick);
        }
        LumenCaller caller = callers.resolve(actor);
        ComputerView view = view(caller);
        List<LumenToolEntry> entries = new ArrayList<>(tools.size());
        for (ComputerTool tool : tools.values()) {
            LumenToolDescriptor descriptor = tool.descriptor();
            Optional<String> blocked = blocked(caller, descriptor);
            entries.add(new LumenToolEntry(descriptor.name(), descriptor.description(), descriptor.kind(),
                    blocked.isEmpty(), blocked.orElse(""), descriptor.parameters().toJson()));
        }
        String role = caller.own().map(seat -> seat.role().id()).orElse("");
        outbound.send(actor, new LumenReply.Catalog(requestId, view, role, entries, callers.consoles(caller)));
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
        if (caller.computer().availability() == ComputerAvailability.MATCH) {
            // ADR-0142: checked before "not aboard", so a match crew member off her ship is told the real reason.
            return offline(caller);
        }
        if (caller.ship().isEmpty()) {
            return LumenToolResult.of(LumenToolStatus.NOT_ABOARD,
                    "You are not aboard a ship, so there is no ship's computer to ask.");
        }
        if (call.computer() != 0 && call.computer() != caller.computerId()) {
            // ADR-0141 D4: an order given to one ship's computer is never carried out by the next ship's, nor does it
            // open a seat on her.
            return LumenToolResult.of(LumenToolStatus.WRONG_COMPUTER, "That request was meant for the computer of"
                    + " the ship the speaker was aboard before; they are now aboard " + aboard(caller)
                    + ", and nothing was done. Ask again if it is wanted here.");
        }
        callers.prepare(actor, tick);
        caller = callers.resolve(actor);
        if (caller.ship().isEmpty()) {
            return LumenToolResult.of(LumenToolStatus.NOT_ABOARD,
                    "You are not aboard a ship, so there is no ship's computer to ask.");
        }
        if (!caller.computer().availability().operational()) {
            return offline(caller);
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
        Optional<SessionKey> picture = caller.seat().map(LumenCaller.Seat::session);
        if (descriptor.kind() == LumenToolKind.READ) {
            picture.ifPresent(session -> pictures.put(actor, session));
        } else if (arguments.members().containsKey(CONTACT_TOKEN) && picture.isPresent()
                && !picture.get().equals(pictures.get(actor))) {
            // The seat the computer reads through was opened again (or another took its place) since this speaker's
            // contacts were read: its picture numbers its contacts afresh, so an old token could name another ship.
            return LumenToolResult.of(LumenToolStatus.UNAVAILABLE, "The ship's sensor picture has been renewed since"
                    + " its contacts were last read, so that contact token may now name another ship. Read"
                    + " sensor_contacts again and use a token from it.");
        }
        if (descriptor.kind() == LumenToolKind.ACTION) {
            actions.ordered(caller, descriptor.name(), arguments);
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
                    new Pending(actor, call.requestId(), descriptor.name(), tick.tick(), waiting.asked(),
                            waiting.note(), false));
            return null;
        }
        return bounded(((ToolReply.Done) reply).result());
    }

    private Optional<String> blocked(LumenCaller caller, LumenToolDescriptor descriptor) {
        if (descriptor.requiresSeat() && caller.seat().isEmpty() && caller.own().isEmpty()) {
            return Optional.of(caller.seatless().isEmpty()
                    ? "The ship's computer has no station to work from right now."
                    : caller.seatless());
        }
        if (!descriptor.anyOf().isEmpty()
                && Collections.disjoint(caller.domains(), descriptor.anyOf())) {
            // The real reason the computer cannot reach these controls now (a crew member at the console, the
            // Captain's claim, a match), so the model can tell the speaker the one thing that would change it.
            for (CommandDomain domain : descriptor.anyOf()) {
                String why = caller.unreachable().get(domain);
                if (why != null) {
                    return Optional.of(why);
                }
            }
            return Optional.of("This " + LumenExplanations.needs(permissions, descriptor.anyOf())
                    + ", and this ship's computer cannot take those controls here.");
        }
        return Optional.empty();
    }

    private static String aboard(LumenCaller caller) {
        return caller.shipName().isEmpty() ? "another ship" : caller.shipName();
    }

    private static LumenToolResult offline(LumenCaller caller) {
        return new LumenToolResult(LumenToolStatus.COMPUTER_OFFLINE, JsonValue.object()
                .put("availability", caller.computer().availability().name())
                .put("explanation", LumenExplanations.of(caller.computer().availability())).build());
    }

    private static ComputerView view(LumenCaller caller) {
        if (caller.ship().isEmpty()) {
            return caller.computer().availability() == ComputerAvailability.MATCH
                    ? new ComputerView(false, ComputerAvailability.MATCH, 0, 0, 0, 0, 0L, "")
                    : ComputerView.NOT_ABOARD;
        }
        return ComputerView.of(caller.computer(), caller.computerId(), caller.shipName());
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

    private static LumenToolResult outcome(CommandAcknowledgement ack, JsonValue.Obj asked, String note) {
        if (ack.status() == CommandStatus.APPLIED) {
            JsonValue.ObjBuilder body = JsonValue.object()
                    .put("asked", asked)
                    .put("command", ack.kind().id());
            if (!note.isEmpty()) {
                body.put("computer", note);
            }
            return new LumenToolResult(LumenToolStatus.APPLIED, body
                    .put("explanation", "Done: the ship applied the command. Effects that take time (a course, a beam,"
                            + " an engagement) build over the next moments; their status tools report them.").build());
        }
        StationFaultCode reason = ack.reason().orElse(StationFaultCode.COMPONENT_UNAVAILABLE);
        JsonValue.ObjBuilder body = JsonValue.object()
                .put("asked", asked)
                .put("command", ack.kind().id())
                .put("reason", reason.name());
        if (!note.isEmpty()) {
            body.put("computer", note);
        }
        return new LumenToolResult(LumenToolStatus.REFUSED, body.put("explanation", LumenExplanations.of(reason))
                .build());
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
            String note, boolean unwanted) {

        Pending cancelled() {
            return new Pending(actor, requestId, tool, startedTick, asked, note, true);
        }
    }

    /** Two fixed windows: a second and a minute. */
    private static final class Rate {
        private long secondStart = Long.MIN_VALUE;
        private int secondCount;
        private long minuteStart = Long.MIN_VALUE;
        private int minuteCount;
        private long lastCatalogTick = Long.MIN_VALUE;
        private int owedCatalog;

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
