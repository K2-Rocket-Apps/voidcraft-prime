package dev.voidcraft.application.crew;

import dev.voidcraft.application.repair.RepairActionGateway;
import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.crew.CrewActionPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewAction;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Where a crew actor's action goes: a server seat at the station, or the repair gate (ADR-0112 D5).
 *
 * <p><b>No other path.</b> A station order is a {@link CommandEnvelope} submitted through
 * {@link StationGateway#submit} from a seat opened with {@link StationGateway#openSession} — the same eleven
 * stages a player's console key passes, in the same order, deciding the same answer. The only thing a server
 * seat waives is stage 7's physical proximity ({@link StationAccessMode#SERVER}), because until #45 there is no
 * crew body to stand at the console. A repair is a {@link RepairRequest} started through
 * {@link RepairActionGateway#start}, the gate a player's tool use reaches, with its own access, tool, material
 * and hazard checks; on a live server that gate refuses an actor with no body, which is the truthful answer until
 * #45 gives crew one.
 *
 * <p><b>Humans first, by role.</b> A crew seat takes no console while anybody but the crew holds a live lease at
 * any console of the same role on the same ship — a player, ENGAGE ALL, return fire, a kept course — whether the
 * console is exclusive or shared: it submits without a lease and is told {@code NO_CONTROL_LEASE}, which it treats
 * as worth retrying. When anybody but the crew claims a console, every crew seat at a console of that role on that
 * ship gives its console up ({@link LeaseYield}) and the action in flight is answered as interrupted, because a
 * ship's Helm flight control and her engagement are one per ship, not one per console (ADR-0100); and a crew
 * seat's own claim stands no automation seat down ({@link #over}).
 *
 * <p><b>Cost.</b> One seat per working actor at most, opened on the first command and closed when the actor
 * stands down; per tick, one seat renewal per seat, one map read per drained acknowledgement and one result read
 * per repair in flight.
 */
@CalledOn(ThreadRole.GAME)
public final class StationCrewActions implements CrewActionPort, LeaseYield {

    /** Crew seats' session ids: below every other server seat's range and above every player's. */
    public static final long SESSION_BASE = Long.MAX_VALUE - (1L << 23);

    private static final long SLOTS = 1L << 22;

    private static final Set<StationFaultCode> RETRYABLE_STATION = EnumSet.of(
            StationFaultCode.NO_CONTROL_LEASE, StationFaultCode.TARGET_UNAVAILABLE);

    private static final Set<RepairFaultCode> FINAL_REPAIR = EnumSet.of(
            RepairFaultCode.UNKNOWN_TASK, RepairFaultCode.TASK_TARGET_MISMATCH, RepairFaultCode.ACTOR_UNAUTHORIZED,
            RepairFaultCode.PROTECTION_DENIED, RepairFaultCode.STALE_TARGET, RepairFaultCode.TARGET_NOT_REPAIRABLE);

    private final StationGateway gateway;
    private final RepairActionGateway repairs;
    private final ShipDirectory directory;
    private final Map<ActorKey, Seat> seats = new LinkedHashMap<>();
    private final Map<SessionKey, ActorKey> seatHolders = new LinkedHashMap<>();
    private final Map<ActorKey, PendingCommand> commands = new LinkedHashMap<>();
    private final Map<ActorKey, PendingRepair> works = new LinkedHashMap<>();
    private final List<Answer> interrupted = new ArrayList<>();
    private long nextSlot;
    private long nextIncarnation = 1L;

    /**
     * @param gateway the station gateway a console uses
     * @param repairs the repair gate a tool uses
     * @param directory each ship's live incarnation
     */
    public StationCrewActions(StationGateway gateway, RepairActionGateway repairs, ShipDirectory directory) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.repairs = Objects.requireNonNull(repairs, "repairs");
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /** One answer to report to the crew framework. */
    public record Answer(ActorKey actor, long sequence, CrewOutcome outcome) {

        public Answer {
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(outcome, "outcome");
        }
    }

    @Override
    public CrewOutcome dispatch(CrewAttempt attempt, TickStamp tick) {
        Objects.requireNonNull(attempt, "attempt");
        Objects.requireNonNull(tick, "tick");
        var resolved = directory.resolve(attempt.ship());
        var state = directory.stateOf(attempt.ship());
        if (!resolved.isAvailable() || !state.isAvailable() || state.orElseThrow() != ShipLifecycleState.ACTIVE) {
            return CrewOutcome.interrupted("SHIP_NOT_LOADED", true, tick.tick());
        }
        ShipHandle ship = resolved.orElseThrow();
        if (attempt.action() instanceof CrewAction.IssueCommand command) {
            return command(attempt, ship, command, tick);
        }
        return repair(attempt, ship, (CrewAction.StartRepair) attempt.action(), tick);
    }

    @Override
    public void standDown(ActorKey actor, TickStamp tick) {
        Objects.requireNonNull(actor, "actor");
        commands.remove(actor);
        if (works.remove(actor) != null) {
            repairs.interruptActor(actor, RepairFaultCode.INTERRUPTED);
        }
        closeSeat(actor, tick);
    }

    /**
     * Everything answered since the last call: drained command acknowledgements for crew seats, repairs that
     * finished or stopped, and actions interrupted by a player taking a console. Renews every crew seat.
     *
     * @param drained this tick's drained acknowledgements
     * @param tick the tick
     * @return the answers, in order
     */
    public List<Answer> collect(List<CommandAcknowledgement> drained, TickStamp tick) {
        Objects.requireNonNull(drained, "drained");
        Objects.requireNonNull(tick, "tick");
        List<Answer> answers = new ArrayList<>(interrupted);
        interrupted.clear();
        for (CommandAcknowledgement ack : drained) {
            ActorKey actor = seatHolders.get(ack.session());
            PendingCommand pending = actor == null ? null : commands.get(actor);
            if (pending == null || !pending.seat.equals(ack.session()) || pending.envelope != ack.sequence()) {
                continue;
            }
            commands.remove(actor);
            answers.add(new Answer(actor, pending.attempt, answerOf(ack, tick)));
        }
        for (Map.Entry<ActorKey, PendingRepair> entry : List.copyOf(works.entrySet())) {
            Optional<RepairResult> result = repairs.resultOf(entry.getValue().key);
            CrewOutcome outcome = result.map(value -> answerOf(value, tick))
                    .orElseGet(() -> CrewOutcome.interrupted("REPAIR_FORGOTTEN", true, tick.tick()));
            if (!outcome.pending()) {
                works.remove(entry.getKey());
            }
            answers.add(new Answer(entry.getKey(), entry.getValue().attempt, outcome));
        }
        for (Seat seat : List.copyOf(seats.values())) {
            if (!gateway.touch(seat.key, tick).isAvailable()) {
                forget(seat, tick);
            }
        }
        return answers;
    }

    /** @param actor an actor @return the station their seat is at */
    public Optional<StationId> seatOf(ActorKey actor) {
        Seat seat = seats.get(Objects.requireNonNull(actor, "actor"));
        return seat == null ? Optional.empty() : Optional.of(seat.station);
    }

    /** @return how many crew seats are open */
    public int seats() {
        return seats.size();
    }

    @Override
    public boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick) {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(claimant, "claimant");
        if (seatHolders.containsKey(claimant)) {
            return false;
        }
        Optional<StationDescriptor> claimed = gateway.descriptor(station);
        boolean yielded = false;
        for (Seat seat : List.copyOf(seats.values())) {
            if (!seat.station.equals(station) && !(claimed.isPresent() && sameRole(claimed.orElseThrow(), seat))) {
                continue;
            }
            PendingCommand pending = commands.remove(seat.actor);
            if (pending != null) {
                interrupted.add(new Answer(seat.actor, pending.attempt,
                        CrewOutcome.interrupted("STATION_YIELDED", true, tick.tick())));
            }
            closeSeat(seat.actor, tick);
            yielded = true;
        }
        return yielded;
    }

    @Override
    public boolean ownsSession(SessionKey session) {
        return seatHolders.containsKey(Objects.requireNonNull(session, "session"));
    }

    /**
     * The gateway's yield chain with crew seats in it. Every automation seat yields to any claimant at any console
     * of the role it holds (ADR-0100), so in a plain {@link LeaseYield#first} chain a crew seat taking a free
     * second Helm console would stand ENGAGE ALL down or be handed a kept course. Here a crew seat's claim stands
     * nobody down — crew outrank neither automation nor a player — while anybody else's claim is put to the
     * automation first and then to the crew seats, so a player who sits down takes the console from either.
     *
     * @param automation the existing chain
     * @return the chain the gateway should use
     */
    public LeaseYield over(LeaseYield automation) {
        Objects.requireNonNull(automation, "automation");
        StationCrewActions crew = this;
        return new LeaseYield() {
            @Override
            public boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick) {
                if (crew.ownsSession(claimant)) {
                    return false;
                }
                boolean automated = automation.yieldStation(station, claimant, claim, tick);
                return crew.yieldStation(station, claimant, claim, tick) || automated;
            }

            @Override
            public boolean watchedOnSit(StationId station) {
                return automation.watchedOnSit(station);
            }

            @Override
            public boolean ownsSession(SessionKey session) {
                return crew.ownsSession(session) || automation.ownsSession(session);
            }
        };
    }

    // -----------------------------------------------------------------

    private CrewOutcome command(CrewAttempt attempt, ShipHandle ship, CrewAction.IssueCommand command,
            TickStamp tick) {
        Optional<StationDescriptor> station = gateway.descriptor(command.station());
        if (station.isEmpty() || !station.orElseThrow().ship().equals(attempt.ship())) {
            return CrewOutcome.refused("NO_SUCH_STATION", true, tick.tick());
        }
        Seat seat = seats.get(attempt.actor());
        if (seat != null && (!seat.station.equals(command.station()) || !seat.ship.equals(ship))) {
            closeSeat(attempt.actor(), tick);
            seat = null;
        }
        if (seat == null) {
            SessionKey key = new SessionKey(SESSION_BASE + freeSlot(), nextIncarnation++);
            StationResult<StationSession> opened = gateway.openSession(key, attempt.actor(), ship,
                    command.station(), StationAccessMode.SERVER, tick);
            if (!opened.isAvailable()) {
                Optional<StationFaultCode> fault = opened.fault().map(StationFault::code);
                return CrewOutcome.refused(fault.map(Enum::name).orElse("SESSION_REFUSED"),
                        fault.map(StationCrewActions::retryable).orElse(true), tick.tick());
            }
            seat = new Seat(attempt.actor(), key, command.station(), ship);
            seats.put(attempt.actor(), seat);
            seatHolders.put(key, attempt.actor());
        }
        if (gateway.leaseOf(seat.key).isEmpty() && free(station.orElseThrow(), seat.key, tick)) {
            gateway.acquire(seat.key, tick);
        }
        long envelope = seat.nextSequence++;
        CommandAcknowledgement ack = gateway.submit(new CommandEnvelope(seat.key, envelope, command.kind(), ship,
                command.station(), command.target(), command.payload()), tick);
        if (ack.status() == CommandStatus.ACCEPTED) {
            commands.put(attempt.actor(), new PendingCommand(seat.key, envelope, attempt.sequence()));
            return CrewOutcome.inProgress(tick.tick());
        }
        return answerOf(ack, tick);
    }

    /**
     * Whether a station can be taken without taking it, or its role, from anybody: nobody but this seat holds a live
     * lease on it, and nobody but the crew holds one at any other console of its role on its ship. Two crew seats
     * may share a shared console's role; an exclusive console is never shared.
     */
    private boolean free(StationDescriptor station, SessionKey seat, TickStamp tick) {
        for (ControlLease lease : gateway.leasesAt(station.id())) {
            if (!lease.holder().equals(seat) && !lease.expiredAt(tick.tick())
                    && (station.sharing() == ControlSharing.EXCLUSIVE || !seatHolders.containsKey(lease.holder()))) {
                return false;
            }
        }
        for (StationDescriptor other : gateway.stationsOf(station.ship())) {
            if (other.id().equals(station.id()) || !other.role().equals(station.role())) {
                continue;
            }
            for (ControlLease lease : gateway.leasesAt(other.id())) {
                if (!seatHolders.containsKey(lease.holder()) && !lease.expiredAt(tick.tick())) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean sameRole(StationDescriptor claimed, Seat seat) {
        Optional<StationDescriptor> held = gateway.descriptor(seat.station);
        return held.isPresent() && held.orElseThrow().ship().equals(claimed.ship())
                && held.orElseThrow().role().equals(claimed.role());
    }

    /** The next session slot no open crew seat is using; slots wrap, and a live seat's is never handed out again. */
    private long freeSlot() {
        Set<Long> live = new HashSet<>();
        for (Seat seat : seats.values()) {
            live.add(seat.key.session() - SESSION_BASE);
        }
        long slot = nextSlot;
        while (live.contains(slot)) {
            slot = (slot + 1) % SLOTS;
        }
        nextSlot = (slot + 1) % SLOTS;
        return slot;
    }

    private CrewOutcome repair(CrewAttempt attempt, ShipHandle ship, CrewAction.StartRepair repair, TickStamp tick) {
        Optional<RepairTask> task = repairs.taskAt(ship, repair.cell(), repair.tool());
        if (task.isEmpty()) {
            return CrewOutcome.refused("NO_REPAIR_TASK", false, tick.tick());
        }
        RepairActionKey key = new RepairActionKey(attempt.actor(), attempt.sequence());
        RepairResult result = repairs.start(new RepairRequest(key, task.orElseThrow().id(),
                task.orElseThrow().target()), tick);
        CrewOutcome outcome = answerOf(result, tick);
        if (outcome.pending()) {
            works.put(attempt.actor(), new PendingRepair(key, attempt.sequence()));
        }
        return outcome;
    }

    private static CrewOutcome answerOf(CommandAcknowledgement ack, TickStamp tick) {
        if (ack.status() == CommandStatus.APPLIED) {
            return CrewOutcome.applied(tick.tick());
        }
        if (ack.status() == CommandStatus.ACCEPTED) {
            return CrewOutcome.inProgress(tick.tick());
        }
        StationFaultCode fault = ack.reason().orElseThrow();
        return CrewOutcome.refused(fault.name(), retryable(fault), tick.tick());
    }

    private static CrewOutcome answerOf(RepairResult result, TickStamp tick) {
        return switch (result.status()) {
            case STARTED, READY_TO_COMMIT -> CrewOutcome.inProgress(tick.tick());
            case COMPLETED -> CrewOutcome.applied(tick.tick());
            case INTERRUPTED -> {
                RepairFaultCode fault = result.fault().orElse(RepairFaultCode.INTERRUPTED);
                yield CrewOutcome.interrupted(fault.name(), retryable(fault), tick.tick());
            }
            case REFUSED -> {
                RepairFaultCode fault = result.fault().orElse(RepairFaultCode.CONTEXT_REFUSED);
                yield CrewOutcome.refused(fault.name(), retryable(fault), tick.tick());
            }
        };
    }

    /**
     * A station refusal that may pass: a transient one, a console somebody else holds, a target out of sight.
     *
     * @param fault the refusal
     * @return true when trying again later can succeed
     */
    static boolean retryable(StationFaultCode fault) {
        return fault.faultClass() == FaultClass.TRANSIENT || RETRYABLE_STATION.contains(fault);
    }

    /**
     * A repair refusal that may pass: anything but the task or target being wrong or the actor not entitled.
     *
     * @param fault the refusal
     * @return true when trying again later can succeed
     */
    static boolean retryable(RepairFaultCode fault) {
        return !FINAL_REPAIR.contains(fault);
    }

    private void closeSeat(ActorKey actor, TickStamp tick) {
        Seat seat = seats.get(actor);
        if (seat == null) {
            return;
        }
        gateway.release(seat.key, tick);
        gateway.closeSession(seat.key, tick);
        forget(seat, tick);
    }

    private void forget(Seat seat, TickStamp tick) {
        seats.remove(seat.actor);
        seatHolders.remove(seat.key);
        PendingCommand pending = commands.get(seat.actor);
        if (pending != null && pending.seat.equals(seat.key)) {
            commands.remove(seat.actor);
            interrupted.add(new Answer(seat.actor, pending.attempt,
                    CrewOutcome.interrupted("SEAT_CLOSED", true, tick.tick())));
        }
    }

    /** One crew seat. */
    private static final class Seat {
        final ActorKey actor;
        final SessionKey key;
        final StationId station;
        final ShipHandle ship;
        long nextSequence = 1L;

        Seat(ActorKey actor, SessionKey key, StationId station, ShipHandle ship) {
            this.actor = actor;
            this.key = key;
            this.station = station;
            this.ship = ship;
        }
    }

    private record PendingCommand(SessionKey seat, long envelope, long attempt) {
    }

    private record PendingRepair(RepairActionKey key, long attempt) {
    }
}
