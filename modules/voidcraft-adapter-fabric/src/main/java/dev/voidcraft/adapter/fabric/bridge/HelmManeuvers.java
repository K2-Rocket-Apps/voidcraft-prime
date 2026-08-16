package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;

/**
 * The discrete Helm maneuver presets a console button drives.
 *
 * <p>A physical console offers fixed levers, not an analog joystick, so intent here is a bounded
 * set of full-deflection stick presets rather than continuous input — the same honest simplicity
 * a submarine's or freighter's helm console has always had. {@link HelmIntent}'s continuous range
 * remains the authoritative contract other Helm clients (a future keybind-driven cockpit view, an
 * NPC, automation) may still use; this is one operator surface reaching it.
 */
final class HelmManeuvers {

    private static final double FULL = 1.0;

    private HelmManeuvers() {
    }

    /**
     * The intent one console button requests.
     *
     * @param buttonId the button
     * @return the intent, empty when the id is not a maneuver button
     */
    static Optional<HelmIntent> forButton(int buttonId) {
        return switch (buttonId) {
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE ->
                    Optional.of(translate(0, 0, FULL));
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 1 ->
                    Optional.of(translate(0, 0, -FULL));
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 2 ->
                    Optional.of(translate(0, FULL, 0));
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 3 ->
                    Optional.of(translate(0, -FULL, 0));
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 4 ->
                    Optional.of(translate(-FULL, 0, 0));
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 5 ->
                    Optional.of(translate(FULL, 0, 0));
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 6 -> Optional.of(yaw(-FULL));
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 7 -> Optional.of(yaw(FULL));
            case BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 8 -> Optional.of(HelmIntent.IDLE);
            case BridgeStationBlockEntity.BUTTON_HELM_EMERGENCY_STOP -> Optional.of(new HelmIntent(
                    ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                    0.0, AssistFlags.NONE, true));
            default -> Optional.empty();
        };
    }

    private static HelmIntent translate(double x, double y, double z) {
        return new HelmIntent(
                new ModelVector(x, y, z), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                FULL, AssistFlags.NONE, false);
    }

    private static HelmIntent yaw(double amount) {
        return new HelmIntent(
                ModelVector.ZERO, new ModelVector(0, amount, 0), Optional.empty(), Optional.empty(),
                FULL, AssistFlags.NONE, false);
    }
}
