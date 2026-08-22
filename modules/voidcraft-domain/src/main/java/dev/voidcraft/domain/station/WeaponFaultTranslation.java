package dev.voidcraft.domain.station;

import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.weapon.WeaponFaultCode;

/** Maps the weapon subsystem's refusals onto the ADR-0002 Decision D5 taxonomy. */
final class WeaponFaultTranslation {

    private WeaponFaultTranslation() {
    }

    static StationFaultCode translate(WeaponFaultCode code) {
        return switch (code) {
            case WEAPON_UNKNOWN, FRAME_VERSION_MISMATCH, STALE_REVISION -> StationFaultCode.TARGET_UNAVAILABLE;
            case ON_COOLDOWN, INSUFFICIENT_CHARGE, OVERHEATED -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case INOPERATIVE, OUT_OF_RANGE, OUT_OF_ARC -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }
}
