package dev.voidcraft.domain.power;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerFault;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerPriority;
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
 * Origin gate in front of {@link PowerAllocationSystem}'s priority and transient surface.
 *
 * <p>Priority is a desired-state command: CLIENT origins need the same engineering authority
 * breaker commands do, a strictly increasing sequence, and the per-tick budget. Later sequences
 * in the same tick overwrite the band. Transient reservation is SERVER-only — weapons and
 * shields call it from the same tick that will consume the watts; a client cannot invent load.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerAllocationCommands {

    /** Distinct allocation commands one actor may issue in one tick before refusal. */
    public static final int MAX_COMMANDS_PER_TICK = 8;

    private final PowerAllocationSystem system;
    private final PowerSwitchAuthority authority;
    private final Map<ActorKey, Session> sessions = new LinkedHashMap<>();

    /**
     * @param system the authoritative allocator
     * @param authority the server-owned actor entitlement check
     */
    public PowerAllocationCommands(
            PowerAllocationSystem system, PowerSwitchAuthority authority) {
        this.system = Objects.requireNonNull(system, "system");
        this.authority = Objects.requireNonNull(authority, "authority");
    }

    /**
     * Commands a consumer's shedding band if origin, authority, sequence, and rate admit it.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor
     * @param consumer the load
     * @param priority the commanded band
     * @param sequence strictly increasing per-actor command sequence
     * @param tick the admitting tick
     * @return the band, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<PowerPriority> setPriority(
            PowerCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey consumer,
            PowerPriority priority,
            long sequence,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(tick, "tick");
        if (sequence <= 0L) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.STALE_SEQUENCE, ship, consumer));
        }
        if (origin == PowerCommandOrigin.CLIENT) {
            if (!authority.maySwitch(actor, ship.ship())) {
                return PowerResult.unavailable(
                        PowerFault.of(PowerFaultCode.UNAUTHORIZED_ORIGIN, ship, consumer));
            }
            Session session = sessions.computeIfAbsent(actor, ignored -> new Session());
            if (sequence <= session.lastSequence) {
                return PowerResult.unavailable(
                        PowerFault.of(PowerFaultCode.STALE_SEQUENCE, ship, consumer));
            }
            if (session.lastTick != tick.tick()) {
                session.lastTick = tick.tick();
                session.commandsThisTick = 0;
            }
            if (session.commandsThisTick >= MAX_COMMANDS_PER_TICK) {
                return PowerResult.unavailable(
                        PowerFault.of(PowerFaultCode.RATE_LIMITED, ship, consumer));
            }
            // The budget counts every command admitted past the authority gate, successful or
            // not — otherwise an actor could spend unbounded validation work on commands that
            // are guaranteed to fail. The sequence advances only on success so a refused
            // command may be corrected and resubmitted under the same budget.
            session.commandsThisTick++;
            PowerResult<PowerPriority> result = system.setPriority(ship, consumer, priority);
            if (result.isAvailable()) {
                session.lastSequence = sequence;
            }
            return result;
        }
        return system.setPriority(ship, consumer, priority);
    }

    /**
     * Adds same-tick extra demand. CLIENT origins are refused before any state is allocated.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param consumer the load
     * @param extraWatts additional demand
     * @return the extra watts, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<Integer> reserveTransient(
            PowerCommandOrigin origin, ShipHandle ship, ComponentKey consumer, int extraWatts) {
        Objects.requireNonNull(origin, "origin");
        if (origin == PowerCommandOrigin.CLIENT) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.UNAUTHORIZED_ORIGIN, ship, consumer));
        }
        return system.reserveTransient(ship, consumer, extraWatts);
    }

    /**
     * Releases the bounded rate state of a departing actor.
     *
     * @param actor the disconnecting actor
     */
    public void disconnect(ActorKey actor) {
        sessions.remove(Objects.requireNonNull(actor, "actor"));
    }

    private static final class Session {
        private long lastSequence;
        private long lastTick = Long.MIN_VALUE;
        private int commandsThisTick;
    }
}
