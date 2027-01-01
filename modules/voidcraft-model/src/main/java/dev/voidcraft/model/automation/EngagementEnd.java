package dev.voidcraft.model.automation;

import dev.voidcraft.model.helm.AutopilotRelease;
import java.util.Objects;
import java.util.Optional;

/**
 * Why a ship's ENGAGE ALL automation stood down, or refused to start (ADR-0087). Kept after it has
 * ended, so the crew who did not end it can read what did.
 *
 * <p>Ordinals ride the Tactical and Helm status words, so constants are appended, never inserted.
 */
public enum EngagementEnd {

    /** The crew pressed Disengage, or a developer turned it off. */
    DISENGAGED,

    /** A crew member sat down at the Helm and took its controls. */
    CREW_TOOK_HELM,

    /** A crew member took the Tactical console's controls. */
    CREW_TOOK_TACTICAL,

    /** All Stop was ordered at the Helm. */
    ALL_STOP,

    /** Emergency Stop was ordered at the Helm. */
    EMERGENCY_STOP,

    /** A manual maneuver key took the Helm's stick back from its autopilot. */
    MANUAL_HELM,

    /** One of its seats lost its control lease for any other reason: taken over, timed out, fenced. */
    CONTROL_LOST,

    /** The ship left the active set: unloaded, fenced or retired. */
    SHIP_UNLOADED,

    /** It could not start: the ship has no Helm or no Tactical console bound. */
    NO_STATIONS,

    /** It could not start: a crew member other than the one who ordered it holds the Helm or Tactical. */
    STATION_CREWED,

    /** It could not start: the ship carries no weapon mount or launcher to fight with. */
    NO_WEAPONS,

    /** It could not start: the station protocol refused one of its seats. */
    SEAT_REFUSED,

    /** A pursuit's one target was destroyed, or left her sensors for good (ADR-0106): it holds station. */
    TARGET_DESTROYED,

    /** It could not start: a pursuit was ordered with no target designated, or a friendly one (ADR-0106). */
    NO_TARGET,

    /**
     * A pursuit's one target left her sensors, and stayed out of them, while it still exists, or came to read
     * friendly (ADR-0106): it holds station. Never reported as destroyed.
     */
    TARGET_LOST,
    /** The last confirmed scan shows that the ship cannot continue fighting. */
    TARGET_DISABLED;

    /**
     * The end an autopilot release means, when the automation had engaged that autopilot itself.
     *
     * @param release why the autopilot let go of the stick
     * @return the end, empty for a release the automation itself caused (it turned it off, or it
     *     was already standing down)
     */
    public static Optional<EngagementEnd> ofAutopilotRelease(AutopilotRelease release) {
        return switch (Objects.requireNonNull(release, "release")) {
            case ALL_STOP -> Optional.of(ALL_STOP);
            case EMERGENCY_STOP -> Optional.of(EMERGENCY_STOP);
            case MANUAL_INPUT -> Optional.of(MANUAL_HELM);
            case CONTROL_LOST -> Optional.of(CONTROL_LOST);
            case SHIP_UNLOADED -> Optional.of(SHIP_UNLOADED);
            // ADR-0171: the crew took her to warp; whatever the automation was flying, it no longer has her.
            case WARP -> Optional.of(CONTROL_LOST);
            case COMMANDED_OFF -> Optional.empty();
        };
    }

    /**
     * Whether the automation never started, rather than started and stood down.
     *
     * @return true for the five refusals
     */
    public boolean refusedStart() {
        return this == NO_STATIONS || this == STATION_CREWED || this == NO_WEAPONS || this == SEAT_REFUSED
                || this == NO_TARGET;
    }
}
