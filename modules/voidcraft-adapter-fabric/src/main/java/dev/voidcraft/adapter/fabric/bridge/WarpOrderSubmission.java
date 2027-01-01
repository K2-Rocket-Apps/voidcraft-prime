package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.Objects;
import java.util.Optional;

/**
 * What became of a warp order a console was asked to send (Issue #43, ADR-0171 D4; ADR-0185 to ADR-0187): the
 * pipeline's answer, or why the console sent nothing. The two reasons a player can meet are told apart, because on
 * 2027-01-01 a Helm whose seat was gone said "This console gives no warp orders" ten times and nothing named the cause.
 *
 * @param ack the pipeline's answer, present exactly when {@code unsent} is {@link Unsent#NONE}
 * @param unsent why nothing was sent, or {@link Unsent#NONE}
 */
public record WarpOrderSubmission(Optional<CommandAcknowledgement> ack, Unsent unsent) {

    /** Why a console sent no warp order. */
    public enum Unsent {
        /** It was sent: {@link #ack} is the answer. */
        NONE,
        /** This console's role gives no such order (a Tactical console, or a chase order from Engineering). */
        NO_WARP_ORDERS,
        /** It gives the order, but the player holds no seat here: their session is gone. */
        NOT_AT_CONTROLS,
        /** It gives the order, but it is bound to no ship now, or the runtime is down. */
        NOT_BOUND
    }

    public WarpOrderSubmission {
        Objects.requireNonNull(ack, "ack");
        Objects.requireNonNull(unsent, "unsent");
        if (ack.isPresent() != (unsent == Unsent.NONE)) {
            throw new IllegalArgumentException("an answer exactly when it was sent: " + unsent);
        }
    }

    /** @return a sent order's submission */
    static WarpOrderSubmission sent(CommandAcknowledgement ack) {
        return new WarpOrderSubmission(Optional.of(ack), Unsent.NONE);
    }

    /** @return an order not sent, for that reason */
    static WarpOrderSubmission unsent(Unsent why) {
        return new WarpOrderSubmission(Optional.empty(), why);
    }

    /**
     * The station command a console of a role sends a warp order as: the Helm's {@code warp.helm}, Engineering's
     * {@code warp.engineering}, the Captain's {@code warp.command}; INTERCEPT and SLIPSTREAM are navigation orders the
     * Helm and the Captain's chair send.
     *
     * @param role the console's role
     * @param payload the order
     * @return the command kind, empty when this role gives no such order
     * @throws IllegalArgumentException when the payload is no warp order
     */
    public static Optional<StationCommandKind> kindFor(StationRole role, CommandPayload payload) {
        Objects.requireNonNull(role, "role");
        if (payload instanceof CommandPayload.InterceptPayload) {
            // ADR-0186: the Captain's chair sends it too, decided against the Captain's claim on the Helm (ADR-0132).
            return helmOrCaptain(role) ? Optional.of(StationCommandKinds.NAV_INTERCEPT) : Optional.empty();
        }
        if (payload instanceof CommandPayload.SlipstreamPayload
                || payload instanceof CommandPayload.SlipstreamCancelPayload) {
            // ADR-0187: from the Captain's chair too, as INTERCEPT is.
            return helmOrCaptain(role) ? Optional.of(StationCommandKinds.NAV_SLIPSTREAM) : Optional.empty();
        }
        if (!(payload instanceof CommandPayload.WarpPayload)
                && !(payload instanceof CommandPayload.WarpFactorPayload)) {
            throw new IllegalArgumentException("not a warp order: " + payload);
        }
        if (role.equals(StationRoles.HELM)) {
            return Optional.of(StationCommandKinds.WARP_HELM);
        }
        if (role.equals(StationRoles.ENGINEERING)) {
            return Optional.of(StationCommandKinds.WARP_ENGINEERING);
        }
        if (role.equals(StationRoles.CAPTAIN)) {
            return Optional.of(StationCommandKinds.WARP_COMMAND);
        }
        return Optional.empty();
    }

    private static boolean helmOrCaptain(StationRole role) {
        return role.equals(StationRoles.HELM) || role.equals(StationRoles.CAPTAIN);
    }
}
