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
public final class HelmManeuvers {

    private static final double FULL = 1.0;

    private HelmManeuvers() {
    }

    /**
     * One console key: the label it wears and the button id it sends.
     *
     * <p>Named constants rather than an offset written out at each call site, because the console
     * screen and this class are in different modules and the only thing tying a label to an intent
     * was that two lists happened to agree. They are the two halves of the first link of the flight
     * path, and until {@code HelmManeuversTest} existed neither half had a test at all.
     *
     * @param translationKey the label the screen renders
     * @param buttonId what {@code clickMenuButton} carries, and what {@link #forButton} reads
     */
    public record Key(String translationKey, int buttonId) {

        private static Key maneuver(String translationKey, int offset) {
            return new Key(translationKey,
                    BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + offset);
        }
    }

    /** Push the hull along ship +Z. */
    public static final Key FORWARD = Key.maneuver("voidcraft.helm.forward", 0);
    /** Push the hull along ship -Z. */
    public static final Key BACK = Key.maneuver("voidcraft.helm.back", 1);
    /** Push the hull along ship +Y. */
    public static final Key UP = Key.maneuver("voidcraft.helm.up", 2);
    /** Push the hull along ship -Y. */
    public static final Key DOWN = Key.maneuver("voidcraft.helm.down", 3);
    /*
     * Ship axes are right-handed with +Y up and +Z the bow (ADR-0006), so a helmsman facing forward
     * has +X on their left: port is +X and starboard -X, and a turn to the left is a positive
     * rotation about +Y. Until ADR-0062 these keys had it the other way round, and Port slid her to
     * the right.
     */

    /** Push the hull along ship +X, to the helmsman's left. */
    public static final Key PORT = Key.maneuver("voidcraft.helm.port", 5);
    /** Push the hull along ship -X, to the helmsman's right. */
    public static final Key STARBOARD = Key.maneuver("voidcraft.helm.starboard", 4);
    /** Yaw the hull about ship +Y: the bow swings to port. */
    public static final Key YAW_LEFT = Key.maneuver("voidcraft.helm.yaw_left", 7);
    /** Yaw the hull about ship -Y: the bow swings to starboard. */
    public static final Key YAW_RIGHT = Key.maneuver("voidcraft.helm.yaw_right", 6);
    /** Stop asking for anything. The hull coasts; it does not brake. */
    public static final Key ALL_STOP = Key.maneuver("voidcraft.helm.all_stop", 8);
    /** Latch the emergency stop, which is the only preset that damps velocity. */
    public static final Key EMERGENCY_STOP = new Key(
            "voidcraft.helm.emergency_stop", BridgeStationBlockEntity.BUTTON_HELM_EMERGENCY_STOP);

    /**
     * The intent one console button requests.
     *
     * @param buttonId the button
     * @return the intent, empty when the id is not a maneuver button
     */
    public static Optional<HelmIntent> forButton(int buttonId) {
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
