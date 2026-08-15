package dev.voidcraft.domain.power;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerFault;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Origin gate in front of {@link ReactorThermalSystem}'s Engineering surface.
 *
 * <p>Scram, shutdown, restart, target, and flush are desired-state commands: CLIENT origins need
 * the same engineering authority breaker commands do, a strictly increasing sequence, and the
 * per-tick budget (ADR-0017 D6). SERVER origins skip the gate — automation and protection use
 * the identical authoritative surface, not a parallel one. Cooling-damage injection is the
 * SERVER-only fault-injection surface; a CLIENT origin is refused before any state exists.
 */
@CalledOn(ThreadRole.GAME)
public final class ReactorCommands {

    /** Distinct reactor commands one actor may issue in one tick before refusal. */
    public static final int MAX_COMMANDS_PER_TICK = 8;

    private final ReactorThermalSystem system;
    private final PowerSwitchAuthority authority;
    private final Map<ActorKey, Session> sessions = new LinkedHashMap<>();

    /**
     * @param system the authoritative reactor system
     * @param authority the server-owned actor entitlement check
     */
    public ReactorCommands(ReactorThermalSystem system, PowerSwitchAuthority authority) {
        this.system = Objects.requireNonNull(system, "system");
        this.authority = Objects.requireNonNull(authority, "authority");
    }

    /**
     * Emergency shutdown if origin, authority, sequence, and rate admit it.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor
     * @param reactor the generator component
     * @param sequence strictly increasing per-actor command sequence
     * @param tick the admitting tick
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> scram(
            PowerCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey reactor,
            long sequence,
            TickStamp tick) {
        return gated(origin, ship, actor, reactor, sequence, tick,
                () -> system.scram(ship, reactor));
    }

    /**
     * Orderly shutdown if origin, authority, sequence, and rate admit it.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor
     * @param reactor the generator component
     * @param sequence strictly increasing per-actor command sequence
     * @param tick the admitting tick
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> shutdown(
            PowerCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey reactor,
            long sequence,
            TickStamp tick) {
        return gated(origin, ship, actor, reactor, sequence, tick,
                () -> system.shutdown(ship, reactor));
    }

    /**
     * Restart if origin, authority, sequence, rate, and thermal state admit it.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor
     * @param reactor the generator component
     * @param sequence strictly increasing per-actor command sequence
     * @param tick the admitting tick
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> restart(
            PowerCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey reactor,
            long sequence,
            TickStamp tick) {
        return gated(origin, ship, actor, reactor, sequence, tick,
                () -> system.restart(ship, reactor));
    }

    /**
     * Commands an output target if origin, authority, sequence, and rate admit it.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor
     * @param reactor the generator component
     * @param targetWatts the commanded watts, or AUTO
     * @param sequence strictly increasing per-actor command sequence
     * @param tick the admitting tick
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> setTarget(
            PowerCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey reactor,
            int targetWatts,
            long sequence,
            TickStamp tick) {
        return gated(origin, ship, actor, reactor, sequence, tick,
                () -> system.setTarget(ship, reactor, targetWatts));
    }

    /**
     * Requests a coolant flush if origin, authority, sequence, rate, and coolant admit it.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor
     * @param reactor the generator component
     * @param sequence strictly increasing per-actor command sequence
     * @param tick the admitting tick
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> flushCoolant(
            PowerCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey reactor,
            long sequence,
            TickStamp tick) {
        return gated(origin, ship, actor, reactor, sequence, tick,
                () -> system.flushCoolant(ship, reactor));
    }

    /**
     * SERVER-only fault injection: sets cooling-path damage. CLIENT origins are refused before
     * any state is allocated.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param reactor the generator component
     * @param permille 0 intact through 1000 severed
     * @return the new mode, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public PowerResult<ReactorMode> injectCoolingDamage(
            PowerCommandOrigin origin, ShipHandle ship, ComponentKey reactor, int permille) {
        Objects.requireNonNull(origin, "origin");
        if (origin == PowerCommandOrigin.CLIENT) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.UNAUTHORIZED_ORIGIN, ship, reactor));
        }
        return system.injectCoolingDamage(ship, reactor, permille);
    }

    /**
     * Releases the bounded rate state of a departing actor.
     *
     * @param actor the disconnecting actor
     */
    public void disconnect(ActorKey actor) {
        sessions.remove(Objects.requireNonNull(actor, "actor"));
    }

    private PowerResult<ReactorMode> gated(
            PowerCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            ComponentKey reactor,
            long sequence,
            TickStamp tick,
            Supplier<PowerResult<ReactorMode>> command) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(tick, "tick");
        if (sequence <= 0L) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.STALE_SEQUENCE, ship, reactor));
        }
        if (origin != PowerCommandOrigin.CLIENT) {
            return command.get();
        }
        if (!authority.maySwitch(actor, ship.ship())) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.UNAUTHORIZED_ORIGIN, ship, reactor));
        }
        Session session = sessions.computeIfAbsent(actor, ignored -> new Session());
        if (sequence <= session.lastSequence) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.STALE_SEQUENCE, ship, reactor));
        }
        if (session.lastTick != tick.tick()) {
            session.lastTick = tick.tick();
            session.commandsThisTick = 0;
        }
        if (session.commandsThisTick >= MAX_COMMANDS_PER_TICK) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.RATE_LIMITED, ship, reactor));
        }
        // The budget counts every command admitted past the authority gate, successful or not;
        // the sequence advances only on success so a refused command may be corrected and
        // resubmitted under the same budget (the Issue #15/#16 discipline).
        session.commandsThisTick++;
        PowerResult<ReactorMode> result = command.get();
        if (result.isAvailable()) {
            session.lastSequence = sequence;
        }
        return result;
    }

    private static final class Session {
        private long lastSequence;
        private long lastTick = Long.MIN_VALUE;
        private int commandsThisTick;
    }
}
