package dev.voidcraft.domain.station;

import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.tractor.TractorFaultCode;

/**
 * How a tractor refusal at stage 10 reads on the station pipeline's coarser vocabulary.
 *
 * <p>Only what a command can be refused for <em>when it is ingested</em> reaches here: an emitter
 * that is not there, not working, or tripped, a designated engage from a seat with no knowledge, and a
 * held beam sent to DOCK on a ship with no dock point for its hull (ADR-0081).
 * An engage's line, lock, range and protection are decided in P7 and reported with their own
 * {@link TractorFaultCode} through {@code inspect tractor}, the journal and the alerts — never by
 * pretending a P3 acknowledgement knew them.
 */
final class TractorFaultTranslation {

    private TractorFaultTranslation() {
    }

    static StationFaultCode translate(TractorFaultCode code) {
        return switch (code) {
            case UNAUTHORIZED_ORIGIN -> StationFaultCode.NO_PERMISSION;
            case NO_EMITTER, NO_DESIGNATION, NO_LOCK, SELF_TARGET, NO_HULL_ON_LINE, TARGET_PROTECTED,
                    TARGET_GONE, NO_DOCK_POINT, DOCK_UNFIT -> StationFaultCode.TARGET_UNAVAILABLE;
            case POWER_LOST -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case SOURCE_LIFECYCLE -> StationFaultCode.LIFECYCLE_INVALIDATED;
            default -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }
}
