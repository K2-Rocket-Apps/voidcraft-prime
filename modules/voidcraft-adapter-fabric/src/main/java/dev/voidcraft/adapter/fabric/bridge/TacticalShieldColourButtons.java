package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Optional;

/**
 * What the Tactical console's shield colour keys ask for (ADR-0060 D13).
 *
 * <p>Each colour has a button id of its own,
 * {@link BridgeStationBlockEntity#BUTTON_TACTICAL_SHIELD_COLOUR_BASE} plus the colour's
 * {@link ShieldColour#wireId()}, so a press is an explicit desired state and the server never reads
 * anything to decide what a press meant. The mapping lives here rather than inline in the block
 * entity so it can be tested without a level: a menu button id is all a press carries, and a
 * mapping that sent every press as blue would look like a working one until somebody chose green.
 */
public final class TacticalShieldColourButtons {

    private TacticalShieldColourButtons() {
    }

    /**
     * The colour one Tactical button id commands.
     *
     * @param buttonId the menu button id the console sent
     * @return the colour, empty when the id is not a shield colour key
     */
    public static Optional<ShieldColour> colourFor(int buttonId) {
        int offset = buttonId - BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_COLOUR_BASE;
        return offset < 0 ? Optional.empty() : ShieldColour.fromWire(offset);
    }

    /**
     * The envelope body a shield colour key submits: {@code voidcraft:shield.set_colour}, aimed at
     * the ship itself rather than a region or a component, carrying the colour the key names.
     *
     * @param buttonId the menu button id the console sent
     * @return the envelope body, empty when the id is not a shield colour key
     */
    public static Optional<TacticalFirePresets.Submit> pressFor(int buttonId) {
        return colourFor(buttonId).map(colour -> new TacticalFirePresets.Submit(
                StationCommandKinds.SHIELD_SET_COLOUR,
                CommandTarget.NONE,
                new CommandPayload.ShieldColourPayload(colour)));
    }
}
