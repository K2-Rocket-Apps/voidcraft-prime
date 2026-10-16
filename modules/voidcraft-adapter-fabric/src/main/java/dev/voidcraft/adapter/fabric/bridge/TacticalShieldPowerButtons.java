package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Optional;

/**
 * What the Tactical console's shield ON and OFF keys ask for.
 *
 * <p>Each state has a button id of its own ({@link BridgeStationBlockEntity#BUTTON_TACTICAL_SHIELD_OFF}
 * and {@link BridgeStationBlockEntity#BUTTON_TACTICAL_SHIELD_ON}), so a press is an explicit desired
 * state rather than a toggle: the server never reads the shield to decide what a press meant, and
 * two quick presses coalesce to the last one. The mapping lives here so it can be tested without a
 * level.
 */
public final class TacticalShieldPowerButtons {

    private TacticalShieldPowerButtons() {
    }

    /**
     * The envelope body a shield ON/OFF key submits: {@code voidcraft:shield.set_enabled}, aimed at
     * the ship itself, carrying the state the key names.
     *
     * @param buttonId the menu button id the console sent
     * @return the envelope body, empty when the id is not a shield ON/OFF key
     */
    public static Optional<TacticalFirePresets.Submit> pressFor(int buttonId) {
        boolean enabled;
        if (buttonId == BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_ON) {
            enabled = true;
        } else if (buttonId == BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_OFF) {
            enabled = false;
        } else {
            return Optional.empty();
        }
        return Optional.of(new TacticalFirePresets.Submit(
                StationCommandKinds.SHIELD_SET_ENABLED,
                CommandTarget.NONE,
                new CommandPayload.ShieldEnabledPayload(enabled)));
    }
}
