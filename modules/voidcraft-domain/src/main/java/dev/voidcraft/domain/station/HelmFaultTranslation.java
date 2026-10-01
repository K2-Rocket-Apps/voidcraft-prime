package dev.voidcraft.domain.station;

import dev.voidcraft.model.helm.HelmFaultCode;
import dev.voidcraft.model.station.StationFaultCode;

/**
 * The Helm session's refusals in the station pipeline's vocabulary, so a pilot gets one set of
 * words whichever Helm kind — stick, throttle or autopilot — was refused.
 */
final class HelmFaultTranslation {

    private HelmFaultTranslation() {
    }

    /**
     * @param code the Helm session's refusal
     * @return the ADR-0002 code it is reported as
     */
    static StationFaultCode translate(HelmFaultCode code) {
        return switch (code) {
            case SHIP_UNKNOWN, SHIP_UNLOADED -> StationFaultCode.SHIP_NOT_LOADED;
            case EPOCH_SUPERSEDED -> StationFaultCode.LIFECYCLE_INVALIDATED;
            case NO_CONTROL_TOKEN, TOKEN_MISMATCH, NOT_TOKEN_HOLDER, UNAUTHORIZED_ORIGIN ->
                    StationFaultCode.NO_CONTROL_LEASE;
            case STALE_SEQUENCE, REPLAYED_SEQUENCE -> StationFaultCode.REPLAY_OR_SEQUENCE;
            case RATE_LIMITED -> StationFaultCode.RATE_LIMITED;
            case INVALID_INTENT -> StationFaultCode.MALFORMED;
            case ALLOCATOR_FAILED -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }
}
