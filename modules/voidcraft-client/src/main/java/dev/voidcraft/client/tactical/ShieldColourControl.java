package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.model.shield.ShieldColour;
import java.util.Objects;
import java.util.Optional;

/**
 * What the Tactical console's shield colour control says and offers (ADR-0060 D13), decided from
 * the seat's own bridge readout and nothing else.
 *
 * <p>The control shows the colour the server reports for the ship's bubble and offers the next one
 * ({@link ShieldColour#next()}). It never shows a colour the readout did not carry: until a readout
 * with Tactical's shield detail arrives the colour is {@code UNKNOWN} and the control is inert,
 * because offering the colour after one nobody reported would be a guess sent to the server as a
 * command.
 *
 * @param current the colour the readout reports, empty when it reports none
 * @param label the button's text
 * @param tooltip the button's tooltip
 */
public record ShieldColourControl(Optional<ShieldColour> current, ConsoleText label, ConsoleText tooltip) {

    /** The button's text: {@code Shields: <colour> ▸}. */
    public static final String LABEL_KEY = "voidcraft.tactical.shield_colour.button";

    /** The tooltip when the colour is known: the colour, who sees it, and what a press changes it to. */
    public static final String TOOLTIP_KEY = "voidcraft.tactical.shield_colour.tooltip";

    /** The tooltip while no readout has reported the colour. */
    public static final String TOOLTIP_UNKNOWN_KEY = "voidcraft.tactical.shield_colour.tooltip_unknown";

    /** The value the label shows while no readout has reported the colour. */
    public static final String UNKNOWN_KEY = "voidcraft.tactical.shield_colour.unknown";

    public ShieldColourControl {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(tooltip, "tooltip");
    }

    /**
     * The control for the seat's current readout.
     *
     * @param readout the seat's own bridge readout for the ship it stands on, empty when none
     * @return the control
     */
    public static ShieldColourControl of(Optional<BridgeReadoutProjection> readout) {
        Objects.requireNonNull(readout, "readout");
        Optional<ShieldColour> current = readout
                .filter(BridgeReadoutProjection::available)
                .flatMap(projection -> projection.tactical().colour());
        if (current.isEmpty()) {
            return new ShieldColourControl(current,
                    ConsoleText.of(LABEL_KEY, ConsoleText.of(UNKNOWN_KEY)),
                    ConsoleText.of(TOOLTIP_UNKNOWN_KEY));
        }
        ShieldColour colour = current.get();
        return new ShieldColourControl(current,
                ConsoleText.of(LABEL_KEY, ConsoleText.of(nameKey(colour))),
                ConsoleText.of(TOOLTIP_KEY, ConsoleText.of(nameKey(colour)), ConsoleText.of(nameKey(colour.next()))));
    }

    /**
     * The colour a press asks for: the one after the colour the readout reports.
     *
     * @return that colour, empty while the current colour is unknown and the control is inert
     */
    public Optional<ShieldColour> offered() {
        return current.map(ShieldColour::next);
    }

    /**
     * The lang key naming one colour.
     *
     * @param colour the colour
     * @return {@code voidcraft.shield_colour.<name>}
     */
    public static String nameKey(ShieldColour colour) {
        return switch (Objects.requireNonNull(colour, "colour")) {
            case BLUE -> "voidcraft.shield_colour.blue";
            case GREEN -> "voidcraft.shield_colour.green";
            case AMBER -> "voidcraft.shield_colour.amber";
            case VIOLET -> "voidcraft.shield_colour.violet";
        };
    }
}
