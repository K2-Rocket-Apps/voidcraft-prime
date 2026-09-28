package dev.voidcraft.client.helm;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import java.util.List;
import java.util.Objects;

/**
 * The Helm console's Issue #283 readouts, fully decided: every line a lang key and its arguments,
 * every colour a {@link ConsoleState}.
 *
 * @param throttleText the throttle lever as a percentage
 * @param throttlePermille the lever's fill for its bar, {@code [0, 1000]}
 * @param altitudeText her altitude and vertical speed
 * @param autopilotText the autopilot's mode and status, or OFF with why it last let go
 * @param autopilotState how the autopilot line reads
 * @param destinationText where it is flying her to, or a dash
 * @param routeText distance, bearing and time to go, or a dash
 * @param targetText this seat's navigation target and its range, NONE, or LOST
 * @param targetState how the target line reads
 * @param keypadLines the keypad's three axes as the NAV page shows them
 * @param keypadSelected which of them digits go to
 * @param towText whether the hull is towing or held, or a dash (Issue #276)
 * @param towState how the tow line reads
 */
public record HelmNavView(
        ConsoleText throttleText,
        int throttlePermille,
        ConsoleText altitudeText,
        ConsoleText autopilotText,
        ConsoleState autopilotState,
        ConsoleText destinationText,
        ConsoleText routeText,
        ConsoleText targetText,
        ConsoleState targetState,
        List<ConsoleText> keypadLines,
        int keypadSelected,
        ConsoleText towText,
        ConsoleState towState) {

    public HelmNavView {
        Objects.requireNonNull(throttleText, "throttleText");
        Objects.requireNonNull(altitudeText, "altitudeText");
        Objects.requireNonNull(autopilotText, "autopilotText");
        Objects.requireNonNull(autopilotState, "autopilotState");
        Objects.requireNonNull(destinationText, "destinationText");
        Objects.requireNonNull(routeText, "routeText");
        Objects.requireNonNull(targetText, "targetText");
        Objects.requireNonNull(targetState, "targetState");
        Objects.requireNonNull(keypadLines, "keypadLines");
        Objects.requireNonNull(towText, "towText");
        Objects.requireNonNull(towState, "towState");
        keypadLines = List.copyOf(keypadLines);
        if (keypadLines.size() != 3) {
            throw new IllegalArgumentException("three keypad lines, got " + keypadLines.size());
        }
        if (throttlePermille < 0 || throttlePermille > 1000) {
            throw new IllegalArgumentException("throttle must be in [0, 1000], got " + throttlePermille);
        }
        if (keypadSelected < 0 || keypadSelected > 2) {
            throw new IllegalArgumentException("keypad axis must be 0..2, got " + keypadSelected);
        }
    }
}
