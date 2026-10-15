package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import java.util.Objects;
import java.util.Optional;

/**
 * What the Tactical console's shield ON/OFF control says and offers, decided from the seat's own
 * bridge readout and nothing else.
 *
 * <p>While any region is raised the key reads {@code SHD OFF} and a press asks to stand the shield
 * down; once every region is down it reads {@code SHD ON} and a press asks to raise it again. It
 * never offers a state the readout did not carry: until a readout with Tactical's shield detail
 * arrives the control is inert, because a request chosen without knowing the shield's state would
 * be a guess sent to the server as a command.
 *
 * @param raised whether the readout shows any region raised, empty when it reports none
 * @param label the button's text
 * @param tooltip the button's tooltip
 */
public record ShieldPowerControl(Optional<Boolean> raised, ConsoleText label, ConsoleText tooltip) {

    /** The label while the shield is raised: pressing it stands the shield down. */
    public static final String OFF_LABEL_KEY = "voidcraft.tactical.shield_off";

    /** The label while every region is down: pressing it raises the shield. */
    public static final String ON_LABEL_KEY = "voidcraft.tactical.shield_on";

    /** The tooltip while the shield is raised. */
    public static final String OFF_TOOLTIP_KEY = "voidcraft.tactical.shield_off.tooltip";

    /** The tooltip while every region is down. */
    public static final String ON_TOOLTIP_KEY = "voidcraft.tactical.shield_on.tooltip";

    /** The tooltip while no readout has reported the shield. */
    public static final String UNKNOWN_TOOLTIP_KEY = "voidcraft.tactical.shield_power.tooltip_unknown";

    public ShieldPowerControl {
        Objects.requireNonNull(raised, "raised");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(tooltip, "tooltip");
    }

    /**
     * The control for the seat's current readout.
     *
     * @param readout the seat's own bridge readout for the ship it stands on, empty when none
     * @return the control
     */
    public static ShieldPowerControl of(Optional<BridgeReadoutProjection> readout) {
        Objects.requireNonNull(readout, "readout");
        Optional<Boolean> raised = readout
                .filter(BridgeReadoutProjection::available)
                .map(BridgeReadoutProjection::tactical)
                .filter(TacticalStationProjection::present)
                .map(tactical -> tactical.regions().stream()
                        .anyMatch(TacticalStationProjection.ShieldRegionRow::enabled));
        if (raised.isEmpty()) {
            return new ShieldPowerControl(raised, ConsoleText.of(OFF_LABEL_KEY),
                    ConsoleText.of(UNKNOWN_TOOLTIP_KEY));
        }
        return raised.get()
                ? new ShieldPowerControl(raised, ConsoleText.of(OFF_LABEL_KEY), ConsoleText.of(OFF_TOOLTIP_KEY))
                : new ShieldPowerControl(raised, ConsoleText.of(ON_LABEL_KEY), ConsoleText.of(ON_TOOLTIP_KEY));
    }

    /**
     * The state a press asks for: the opposite of what the readout shows.
     *
     * @return {@code false} to stand the shield down, {@code true} to raise it, empty while the
     *     shield's state is unknown and the control is inert
     */
    public Optional<Boolean> offered() {
        return raised.map(now -> !now);
    }
}
