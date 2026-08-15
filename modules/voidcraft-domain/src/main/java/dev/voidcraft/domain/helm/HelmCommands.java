package dev.voidcraft.domain.helm;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmFault;
import dev.voidcraft.model.helm.HelmFaultCode;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * Origin gate in front of {@link HelmSystem}.
 *
 * <p>A CLIENT origin may submit validated intent that names a live token. It cannot grant, revoke,
 * or disconnect: those mint or destroy the Issue #18 placeholder, which is server-owned. The
 * refusal happens here, before session state is reached.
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
     * Grants a control token if {@code origin} is allowed to mint one.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param holder the authenticated actor
     * @param tick the granting tick
     * @return the token, or {@code UNAUTHORIZED_ORIGIN}
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public HelmResult<ControlToken> grant(
            HelmCommandOrigin origin, ShipHandle ship, ActorKey holder, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        if (origin == HelmCommandOrigin.CLIENT) {
            return HelmResult.unavailable(HelmFault.of(HelmFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.grant(ship, holder, tick);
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
