package dev.voidcraft.domain.station;

import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.station.StationFaultCode;

/**
 * Maps the power subsystem's refusals onto the ADR-0002 Decision D5 taxonomy.
 *
 * <p>One table for both power handlers, because two handlers translating the same code
 * differently is how an operator ends up with two vocabularies for one failure.
 *
 * <p>The collapse of {@code COMPONENT_UNKNOWN} and the "not a breaker / not a consumer / not a
 * reactor" codes into a single {@code TARGET_UNAVAILABLE} is the same rule stage 9 applies to
 * sensor entitlement: an actor who can tell "that component does not exist" from "that component
 * is the wrong type" can enumerate a ship's internals by asking.
 */
final class PowerFaultTranslation {

    private PowerFaultTranslation() {
    }

    static StationFaultCode translate(PowerFaultCode code) {
        return switch (code) {
            case SHIP_UNKNOWN -> StationFaultCode.SHIP_NOT_LOADED;
            case EPOCH_SUPERSEDED -> StationFaultCode.LIFECYCLE_INVALIDATED;
            case COMPONENT_UNKNOWN, NOT_A_CONSUMER, NOT_A_BREAKER, NOT_A_REACTOR, INVALID_TARGET ->
                    StationFaultCode.TARGET_UNAVAILABLE;
            case UNAUTHORIZED_ORIGIN -> StationFaultCode.NO_PERMISSION;
            case STALE_SEQUENCE -> StationFaultCode.REPLAY_OR_SEQUENCE;
            case RATE_LIMITED -> StationFaultCode.RATE_LIMITED;
            case RESTART_BLOCKED, FLUSH_UNAVAILABLE -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }
}
