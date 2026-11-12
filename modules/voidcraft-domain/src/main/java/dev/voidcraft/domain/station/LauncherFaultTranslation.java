package dev.voidcraft.domain.station;

import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.station.StationFaultCode;

/**
 * Maps the launcher subsystem's refusals onto the ADR-0002 Decision D5 taxonomy. Mirrors
 * {@link WeaponFaultTranslation} exactly.
 *
 * <p>{@code NO_TARGET_FOR_GUIDED_ROUND} has no {@code WeaponFaultCode} counterpart — a launcher is
 * the only mount that chambers guided rounds — so it is translated by the same reasoning
 * {@link dev.voidcraft.model.station.StationFaultCode#TARGET_UNAVAILABLE}'s own javadoc states for
 * stage 9: the request is missing a target it needed. {@code MAGAZINE_EMPTY} is translated like
 * {@code WeaponFaultCode.INSUFFICIENT_CHARGE}: both name a spent consumable resource, not a
 * component or arc problem.
 */
final class LauncherFaultTranslation {

    private LauncherFaultTranslation() {
    }

    static StationFaultCode translate(LauncherFaultCode code) {
        return switch (code) {
            case LAUNCHER_UNKNOWN, NO_TARGET_FOR_GUIDED_ROUND -> StationFaultCode.TARGET_UNAVAILABLE;
            case ON_COOLDOWN, OVERHEATED, MAGAZINE_EMPTY, UNPOWERED -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case INOPERATIVE, OUT_OF_ARC, MUNITION_UNSUPPORTED -> StationFaultCode.COMPONENT_UNAVAILABLE;
            // ADR-0148: the precise reason rides the fire-result channel; the pipeline only needs "not now".
            case CLOAKED, STEALTH_RECOVERY -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }
}
