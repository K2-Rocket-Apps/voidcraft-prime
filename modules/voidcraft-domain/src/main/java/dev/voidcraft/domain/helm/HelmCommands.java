package dev.voidcraft.domain.helm;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmThrottle;
import dev.voidcraft.model.helm.HoverVertical;
import dev.voidcraft.model.helm.HelmFault;
import dev.voidcraft.model.helm.HelmFaultCode;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Origin gate in front of {@link HelmSystem}.
 *
 * <p>A CLIENT origin may submit validated intent that names a live token. It cannot grant, revoke,
 * or disconnect: those bind or clear the Issue #18 station lease, which is server-owned. The
 * refusal happens here, before session state is reached.
 *
 * <p>Since Issue #18 the production caller of grant, revoke, and disconnect is
 * {@code HelmLeaseBridge}, driven by control-lease events. This class stays the origin gate
 * rather than being folded into it, because the gate is what makes "a client cannot mint control"
 * true for any future caller, not only for the bridge.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmCommands {

    private final HelmSystem system;

    /**
     * @param system the authoritative Helm session
     */
    public HelmCommands(HelmSystem system) {
        this.system = Objects.requireNonNull(system, "system");
    }

    /**
     * Binds control to a station lease if {@code origin} is allowed to.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param holder the authenticated actor
     * @param leaseId the station lease this control is bound to
     * @param tick the granting tick
     * @return the token, or {@code UNAUTHORIZED_ORIGIN}
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<ControlToken> grant(
            HelmCommandOrigin origin,
            ShipHandle ship,
            ActorKey holder,
            long leaseId,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.grant(ship, holder, leaseId, tick);
    }

    /**
     * The live control token, if one is bound.
     *
     * <p>Read-only. It is here so a lease listener can ask whether the lease that just ended is
     * still the one control is bound to, without reaching past the origin gate into the session.
     *
     * @param ship the ship
     * @return the token, empty when the ship is not under control
     */
    public Optional<ControlToken> tokenOf(ShipKey ship) {
        return system.tokenOf(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Revokes the live token if {@code origin} is allowed to.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param tick the revoking tick
     * @return the revoked token
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<ControlToken> revoke(HelmCommandOrigin origin, ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.revoke(ship, tick);
    }

    /**
     * Revokes the live token for a lease handover if {@code origin} is allowed to: the autopilot is set
     * aside for the successor's grant in the same tick rather than released (ADR-0091).
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param tick the handover tick
     * @return the revoked token
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<ControlToken> handOver(HelmCommandOrigin origin, ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.handOver(ship, tick);
    }

    /**
     * Releases every token held by {@code holder} if {@code origin} is allowed to.
     *
     * @param origin where the command came from
     * @param holder the departing actor
     * @param tick the disconnect tick
     * @return how many tokens were released, or a fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<Integer> disconnect(HelmCommandOrigin origin, ActorKey holder, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(holder, "holder");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFaultCode.UNAUTHORIZED_ORIGIN);
        }
        return HelmResult.of(system.disconnect(holder, tick));
    }

    /**
     * Sets the Helm's throttle lever if {@code origin} is allowed to.
     *
     * <p>Server-only, unlike {@link #submitIntent}: the lever is reached through the station
     * pipeline's own handler, which has already resolved the seat and its lease, and there is no
     * path by which a client packet should set it directly (ADR-0077).
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param throttle the new lever position
     * @param tick the admitting tick
     * @return the lever as set, or {@code UNAUTHORIZED_ORIGIN} and the token refusals
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<HelmThrottle> setThrottle(
            HelmCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            long tokenId,
            HelmThrottle throttle,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.setThrottle(ship, actor, tokenId, throttle, tick);
    }

    /**
     * Sets the Helm's power distribution if {@code origin} is allowed to (task #35, ADR-0098). Server-only, as
     * {@link #setThrottle} is.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param distribution the new distribution
     * @param tick the admitting tick
     * @return the distribution as set, or {@code UNAUTHORIZED_ORIGIN} and the token refusals
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<PowerDistribution> setPowerDistribution(
            HelmCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            long tokenId,
            PowerDistribution distribution,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.setPowerDistribution(ship, actor, tokenId, distribution, tick);
    }

    /**
     * Sets how hover's Up and Down are flown if {@code origin} is allowed to (ADR-0064 Amendment 1). Server-only, as
     * {@link #setThrottle} is.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param vertical the new mode
     * @param tick the admitting tick
     * @return the mode as set, or {@code UNAUTHORIZED_ORIGIN} and the token refusals
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<HoverVertical> setVertical(
            HelmCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            long tokenId,
            HoverVertical vertical,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.setVertical(ship, actor, tokenId, vertical, tick);
    }

    /**
     * @param ship the ship
     * @return how her hover flies Up and Down
     */
    public HoverVertical verticalOf(ShipKey ship) {
        return system.verticalOf(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * @param ship the ship
     * @return her Helm's power distribution
     */
    public PowerDistribution distributionOf(ShipKey ship) {
        return system.distributionOf(ship);
    }

    /**
     * Orders the autopilot if {@code origin} is allowed to. Server-only, as {@link #setThrottle} is.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param order the order
     * @param target the seat and contact an {@code APPROACH} or {@code FOLLOW} flies relative to
     * @param tick the admitting tick
     * @return the order in force, or {@code UNAUTHORIZED_ORIGIN} and the token refusals
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<AutopilotOrder> orderAutopilot(
            HelmCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            long tokenId,
            AutopilotOrder order,
            Optional<AutopilotTarget> target,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.engageAutopilot(ship, actor, tokenId, order, target, tick);
    }

    /**
     * The Helm's throttle lever. Read-only, like {@link #tokenOf}.
     *
     * @param ship the ship
     * @return the lever
     */
    public HelmThrottle throttleOf(ShipKey ship) {
        return system.throttleOf(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Admits validated Helm intent. CLIENT is the expected origin for this call.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param actor the authenticated actor claiming the token
     * @param tokenId the claimed token
     * @param sequence strictly increasing command sequence
     * @param intent the validated intent
     * @param tick the admitting tick
     * @return the stored intent
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<HelmIntent> submitIntent(
            HelmCommandOrigin origin,
            ShipHandle ship,
            ActorKey actor,
            long tokenId,
            long sequence,
            HelmIntent intent,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(intent, "intent");
        return system.submitIntent(ship, actor, tokenId, sequence, intent, tick);
    }
}
