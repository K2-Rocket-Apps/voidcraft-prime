package dev.voidcraft.domain.power;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerFault;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Origin gate in front of {@link PowerNetworkSystem}'s engineering surface.
 *
 * <p>A CLIENT origin must present an actor the server-owned {@link PowerSwitchAuthority} approves
 * for the named ship; the refusal happens before any per-actor state is allocated, so an
 * unauthorized actor learns nothing and costs nothing. Admitted actors are then held to a
 * strictly increasing sequence — late, reordered, and replayed packets fail closed — and a
 * per-tick command budget. A SERVER origin skips authority and rate checks but not validation:
 * the breaker must exist, be a breaker, and belong to the live incarnation.
 *
 * <p>No path here can create connectivity: a switch command reaches the graph as edge flags on
 * links that physical conduits already back, per {@link PowerNetworkSystem#setBreaker}.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerCommands {

    /** Distinct breaker commands one actor may issue in one tick before refusal. */
    public static final int MAX_COMMANDS_PER_TICK = 8;

    private final PowerNetworkSystem system;
    private final PowerSwitchAuthority authority;
    private final Map<ActorKey, Session> sessions = new LinkedHashMap<>();

    /**
     * @param system the authoritative power system
     * @param authority the server-owned actor entitlement check
     */
    public PowerCommands(PowerNetworkSystem system, PowerSwitchAuthority authority) {
        this.system = Objects.requireNonNull(system, "system");
        this.authority = Objects.requireNonNull(authority, "authority");
    }

    /**
     * Commands a breaker's switch position if origin, authority, sequence, and rate admit it.
     *
     * @param origin where the command came from
     * @param ship the incarnation the caller believes is live
     * @param actor the authenticated actor issuing the command
     * @param breaker the breaker component
     * @param closed the commanded position
     * @param sequence strictly increasing per-actor command sequence
     * @param tick the admitting tick
     * @return how many edges changed state, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<Integer> setBreaker(
            PowerCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey breaker,
            boolean closed,
            long sequence,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(breaker, "breaker");
        Objects.requireNonNull(tick, "tick");
        if (sequence <= 0L) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.STALE_SEQUENCE, ship, breaker));
        }
        if (origin == PowerCommandOrigin.CLIENT) {
            if (!authority.maySwitch(actor, ship.ship())) {
                return PowerResult.unavailable(
                        PowerFault.of(PowerFaultCode.UNAUTHORIZED_ORIGIN, ship, breaker));
            }
            Session session = sessions.computeIfAbsent(actor, ignored -> new Session());
            if (sequence <= session.lastSequence) {
                return PowerResult.unavailable(
                        PowerFault.of(PowerFaultCode.STALE_SEQUENCE, ship, breaker));
            }
            if (session.lastTick != tick.tick()) {
                session.lastTick = tick.tick();
                session.commandsThisTick = 0;
            }
            if (session.commandsThisTick >= MAX_COMMANDS_PER_TICK) {
                return PowerResult.unavailable(
                        PowerFault.of(PowerFaultCode.RATE_LIMITED, ship, breaker));
            }
            // The budget counts every command admitted past the authority gate, successful or
            // not — otherwise an actor could spend unbounded validation work on commands that
            // are guaranteed to fail. The sequence advances only on success so a refused
            // command may be corrected and resubmitted under the same budget.
            session.commandsThisTick++;
            PowerResult<Integer> result = system.setBreaker(ship, breaker, closed, tick);
            if (result.isAvailable()) {
                session.lastSequence = sequence;
            }
            return result;
        }
        return system.setBreaker(ship, breaker, closed, tick);
    }

    /**
     * Releases the bounded rate state of a departing actor.
     *
     * @param actor the disconnecting actor
     */
    public void disconnect(ActorKey actor) {
        sessions.remove(Objects.requireNonNull(actor, "actor"));
    }

    /** Bounded per-actor admission state. */
    private static final class Session {
        private long lastSequence;
        private long lastTick = Long.MIN_VALUE;
        private int commandsThisTick;
    }
}
