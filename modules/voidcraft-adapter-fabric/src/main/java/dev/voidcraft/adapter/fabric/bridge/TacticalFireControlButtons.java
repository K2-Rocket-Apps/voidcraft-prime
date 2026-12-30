package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.sensor.SensorMode;
import java.util.Optional;

/**
 * Tactical's fire-control array keys (ADR-0192, plan 3.9 R3): one for each {@link SensorMode}, ids 52 to 54, which
 * Tactical had not used. A press orders {@code voidcraft:sensor.set_fire_control_mode} for the console's fire-control
 * arrays: the selected one, or every one when the console's apply-all switch is on, as Science's keys 40 to 42 do for
 * the other arrays. The ids are all the server reads, so they are pinned here and in {@code TacticalButtonIdTest}.
 */
public final class TacticalFireControlButtons {

    /** PASSIVE: the fire-control array listens only, wide, cool and silent. */
    public static final int PASSIVE = 52;
    /** ACTIVE: the array's ordinary reach, cone and heat. */
    public static final int ACTIVE = 53;
    /** FOCUSED: a narrower cone and a longer reach, for a contact the guns are laid on. */
    public static final int FOCUSED = 54;
    /** Borrow one survey array on this seat's designation. This never changes a fire-control array. */
    public static final int SCAN_TARGET = 55;
    /** HOLD has one meaning even when the crew saw an older engagement report. */
    public static final int HOLD_FIRE = 124;

    private TacticalFireControlButtons() {
    }

    /**
     * The mode a key orders.
     *
     * @param buttonId the id a Tactical console sent
     * @return the mode, or empty when the id is not a fire-control key
     */
    public static Optional<SensorMode> modeOf(int buttonId) {
        return switch (buttonId) {
            case PASSIVE -> Optional.of(SensorMode.PASSIVE);
            case ACTIVE -> Optional.of(SensorMode.ACTIVE);
            case FOCUSED -> Optional.of(SensorMode.FOCUSED);
            default -> Optional.empty();
        };
    }

    /**
     * The key that orders a mode.
     *
     * @param mode the mode
     * @return its key's id
     */
    public static int keyOf(SensorMode mode) {
        return switch (mode) {
            case PASSIVE -> PASSIVE;
            case ACTIVE -> ACTIVE;
            case FOCUSED -> FOCUSED;
        };
    }
}
