package dev.voidcraft.domain.station;

import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.weapon.WeaponFaultCode;

/** Maps the weapon subsystem's refusals onto the ADR-0002 Decision D5 taxonomy. */
final class WeaponFaultTranslation {

    private WeaponFaultTranslation() {
    }

    static StationFaultCode translate(WeaponFaultCode code) {
        return switch (code) {
            case WEAPON_UNKNOWN -> StationFaultCode.TARGET_UNAVAILABLE;
            case ON_COOLDOWN, INSUFFICIENT_CHARGE, OVERHEATED -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case INOPERATIVE, OUT_OF_ARC, OWN_HULL_IN_LINE -> StationFaultCode.COMPONENT_UNAVAILABLE;
            // ADR-0148: the precise reason rides the fire-result channel; the pipeline only needs "not now".
            case CLOAKED, STEALTH_RECOVERY -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }
}
