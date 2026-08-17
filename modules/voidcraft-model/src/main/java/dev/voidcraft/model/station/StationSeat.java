package dev.voidcraft.model.station;

import java.util.Objects;
import java.util.Optional;

/**
 * What one attempt to seat an operator at a physical console produced.
 *
 * @param disposition what happened
 * @param session the session the operator now holds, present exactly when seated
 * @param refusal the protocol's named refusal, present exactly when a protocol call refused
 */
public record StationSeat(
        StationSeatDisposition disposition,
        Optional<SessionKey> session,
        Optional<StationFaultCode> refusal) {

    public StationSeat {
        Objects.requireNonNull(disposition, "disposition");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(refusal, "refusal");
        if (disposition.isSeated() != session.isPresent()) {
            throw new IllegalArgumentException(
                    "disposition " + disposition + " and session " + session
                            + " disagree about whether the operator is seated");
        }
        boolean refusedByProtocol = disposition == StationSeatDisposition.SESSION_REFUSED
                || disposition == StationSeatDisposition.LEASE_REFUSED;
        if (refusedByProtocol != refusal.isPresent()) {
            throw new IllegalArgumentException(
                    "disposition " + disposition + " and refusal " + refusal
                            + " disagree about whether the station protocol refused");
        }
    }

    /**
     * A seated operator.
     *
     * @param session the session it holds
     * @return the outcome
     */
    public static StationSeat seated(SessionKey session) {
        return new StationSeat(
                StationSeatDisposition.SEATED, Optional.of(session), Optional.empty());
    }

    /**
     * A refusal decided before any station-protocol call was made.
     *
     * @param disposition {@link StationSeatDisposition#NOT_BOUND} or
     *     {@link StationSeatDisposition#NO_OWNING_SHIP}
     * @return the outcome
     */
    public static StationSeat refused(StationSeatDisposition disposition) {
        return new StationSeat(disposition, Optional.empty(), Optional.empty());
    }

    /**
     * A refusal the station protocol itself decided.
     *
     * @param disposition {@link StationSeatDisposition#SESSION_REFUSED} or
     *     {@link StationSeatDisposition#LEASE_REFUSED}
     * @param refusal the protocol's fault code
     * @return the outcome
     */
    public static StationSeat refused(StationSeatDisposition disposition, StationFaultCode refusal) {
        return new StationSeat(disposition, Optional.empty(), Optional.of(refusal));
    }

    /**
     * Whether the operator is seated and the console's menu should open.
     *
     * @return true only when seated
     */
    public boolean isSeated() {
        return disposition.isSeated();
    }
}
