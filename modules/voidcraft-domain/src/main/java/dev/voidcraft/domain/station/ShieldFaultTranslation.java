package dev.voidcraft.domain.station;

import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.station.StationFaultCode;

/**
 * Maps the shield subsystem's refusals onto the ADR-0002 Decision D5 taxonomy.
 *
 * <p>One table for both shield handlers, matching {@link PowerFaultTranslation}'s rule: two
 * handlers translating the same code differently is how an operator ends up with two
 * vocabularies for one failure. {@code SHIELD_UNKNOWN} collapses into
 * {@code TARGET_UNAVAILABLE} for the same anti-oracle reason stage 9 uses.
 */
final class ShieldFaultTranslation {

    private ShieldFaultTranslation() {
    }

    static StationFaultCode translate(ShieldFaultCode code) {
        return switch (code) {
            case SHIP_NOT_LOADED -> StationFaultCode.SHIP_NOT_LOADED;
            case EPOCH_SUPERSEDED -> StationFaultCode.LIFECYCLE_INVALIDATED;
            case SHIELD_UNKNOWN, EMITTER_INVALID, INVALID_IMPACT, FRAME_VERSION_MISMATCH ->
                    StationFaultCode.TARGET_UNAVAILABLE;
            case UNAUTHORIZED_ORIGIN -> StationFaultCode.NO_PERMISSION;
            case STALE_REVISION, QUADRANT_UNAVAILABLE -> StationFaultCode.COMPONENT_UNAVAILABLE;
            case OVERCHARGE_LIMIT, FREQUENCY_LIMIT -> StationFaultCode.INSUFFICIENT_RESOURCE;
        };
    }
}
