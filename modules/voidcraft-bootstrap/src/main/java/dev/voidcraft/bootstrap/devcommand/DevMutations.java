package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.power.PowerCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.power.PowerFault;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/**
 * The "trigger a supported failure or test scenario" surface: every method calls a real {@code
 * *Commands} class with {@code SERVER} origin — the exact fault-injection lane those classes
 * already document (for example {@code ReactorCommands#injectCoolingDamage}) — and reports back
 * the fault code the domain returned when it refused.
 *
 * <p>{@code SERVER} is not a bypass. It is the same origin production automation and protection
 * systems use; the alternative, {@code CLIENT}, is the one that would go through the rate-limited,
 * lease-checked player lane this tooling is not trying to impersonate.
 */
final class DevMutations {

    /** SERVER-origin calls never need a real per-actor sequence; every call is independent. */
    private static final long SERVER_SEQUENCE = 1L;

    private DevMutations() {
    }

    static String setBreaker(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey breaker, boolean closed) {
        PowerResult<Integer> result = ctx.powerCommands().setBreaker(
                PowerCommandOrigin.SERVER, ship, actor, breaker, closed, SERVER_SEQUENCE, ctx.tick());
        return "breaker " + breaker + (closed ? " closed" : " opened") + ": " + describe(result);
    }

    static String setPriority(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey consumer, PowerPriority priority) {
        PowerResult<PowerPriority> result = ctx.allocationCommands().setPriority(
                PowerCommandOrigin.SERVER, ship, actor, consumer, priority, SERVER_SEQUENCE, ctx.tick());
        return "priority " + consumer + " -> " + priority + ": " + describe(result);
    }

    static String scram(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().scram(
                PowerCommandOrigin.SERVER, ship, actor, reactor, SERVER_SEQUENCE, ctx.tick());
        return "scram " + reactor + ": " + describe(result);
    }

    static String shutdown(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().shutdown(
                PowerCommandOrigin.SERVER, ship, actor, reactor, SERVER_SEQUENCE, ctx.tick());
        return "shutdown " + reactor + ": " + describe(result);
    }

    static String restart(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().restart(
                PowerCommandOrigin.SERVER, ship, actor, reactor, SERVER_SEQUENCE, ctx.tick());
        return "restart " + reactor + ": " + describe(result);
    }

    static String setTarget(
            DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor, int targetWatts) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().setTarget(
                PowerCommandOrigin.SERVER, ship, actor, reactor, targetWatts, SERVER_SEQUENCE, ctx.tick());
        return "setTarget " + reactor + " -> " + targetWatts + "W: " + describe(result);
    }

    static String flushCoolant(DevCommandContext ctx, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        PowerResult<ReactorMode> result = ctx.reactorCommands().flushCoolant(
                PowerCommandOrigin.SERVER, ship, actor, reactor, SERVER_SEQUENCE, ctx.tick());
        return "flushCoolant " + reactor + ": " + describe(result);
    }

    static String injectCoolingDamage(DevCommandContext ctx, ShipHandle ship, ComponentKey reactor, int permille) {
        PowerResult<ReactorMode> result =
                ctx.reactorCommands().injectCoolingDamage(PowerCommandOrigin.SERVER, ship, reactor, permille);
        return "injectCoolingDamage " + reactor + " -> " + permille + "‰: " + describe(result);
    }

    static String setActuatorPowerFraction(
            DevCommandContext ctx, ShipKey ship, ComponentKey actuator, double fraction) {
        ComponentResult<ComponentRecord> result = ctx.propulsionCommands().setPowerFraction(
                PropulsionCommandOrigin.SERVER, actuator, ship, fraction, ctx.tick());
        return "setPowerFraction " + actuator + " -> " + fraction + ": "
                + (result.isAvailable() ? "ok, state=" + result.orElseThrow() : result.fault().orElseThrow().code());
    }

    static String shieldHit(DevCommandContext ctx, ShipHandle ship, WorldPoint impact) {
        Optional<Long> frameVersion = ctx.shields().boundFrameVersion(ship);
        if (frameVersion.isEmpty()) {
            throw new DevCommandException("no shield frame is bound yet for " + ship + "; wait a tick and retry");
        }
        ShieldResult<ShieldHitPlan> resolved = ctx.shieldCommands().resolveImpact(
                ShieldCommandOrigin.SERVER,
                ship,
                frameVersion.get(),
                impact,
                Optional.empty(),
                Optional.empty(),
                ShieldHitCause.FIXTURE,
                "devcommand");
        if (!resolved.isAvailable()) {
            return "shield hit at " + impact + ": resolve refused, " + resolved.fault().orElseThrow().code();
        }
        ShieldResult<ShieldHitResult> committed = ctx.shieldCommands().commit(
                ShieldCommandOrigin.SERVER, ship, resolved.orElseThrow(), ctx.tick());
        if (!committed.isAvailable()) {
            return "shield hit at " + impact + ": commit refused, " + committed.fault().orElseThrow().code();
        }
        return "shield hit at " + impact + ": " + committed.orElseThrow();
    }

    private static String describe(PowerResult<?> result) {
        if (result.isAvailable()) {
            return "ok, value=" + result.orElseThrow();
        }
        PowerFault fault = result.fault().orElseThrow();
        return "refused, " + fault.code();
    }
}
