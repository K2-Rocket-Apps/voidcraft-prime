package dev.voidcraft.domain.station;

import dev.voidcraft.model.pointdefense.PointDefenseFaultCode;
import dev.voidcraft.model.station.StationFaultCode;

/**
 * Maps the point-defense subsystem's refusals onto the ADR-0002 Decision D5 taxonomy. Mirrors
 * {@link WeaponFaultTranslation} and {@link LauncherFaultTranslation}, reduced to the one code
 * {@link PointDefenseFaultCode} actually declares: {@code MOUNT_UNKNOWN} already merges "no such
 * mount" and "untrusted origin" the same way {@code WeaponFaultCode.WEAPON_UNKNOWN} and
 * {@code LauncherFaultCode.LAUNCHER_UNKNOWN} do, so it translates the same way theirs does.
 */
final class PointDefenseFaultTranslation {

    private PointDefenseFaultTranslation() {
    }

    static StationFaultCode translate(PointDefenseFaultCode code) {
        return switch (code) {
            case MOUNT_UNKNOWN -> StationFaultCode.TARGET_UNAVAILABLE;
        };
    }
}
