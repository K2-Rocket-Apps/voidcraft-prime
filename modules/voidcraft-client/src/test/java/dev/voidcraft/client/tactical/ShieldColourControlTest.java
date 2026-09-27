package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.shield.ShieldColour;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0063 D13: the Tactical console's shield colour control says what the readout reports. */
class ShieldColourControlTest {

    private static Optional<BridgeReadoutProjection> readoutIn(ShieldColour colour) {
        TacticalStationProjection blue = TacticalFixtures.shields();
        return Optional.of(TacticalFixtures.readout(
                TacticalStationProjection.of(blue.regions(), colour), AlertLevel.NOMINAL, List.of()));
    }

    @Test
    @DisplayName("the control shows the reported colour and offers the next one, for every colour")
    void showsTheReportedColourAndOffersTheNext() {
        for (ShieldColour colour : ShieldColour.values()) {
            ShieldColourControl control = ShieldColourControl.of(readoutIn(colour));
            assertEquals(Optional.of(colour), control.current());
            assertEquals(Optional.of(colour.next()), control.offered());
            assertEquals(ConsoleText.of(ShieldColourControl.LABEL_KEY,
                    ConsoleText.of(ShieldColourControl.nameKey(colour))), control.label());
            assertEquals(ConsoleText.of(ShieldColourControl.TOOLTIP_KEY,
                    ConsoleText.of(ShieldColourControl.nameKey(colour)),
                    ConsoleText.of(ShieldColourControl.nameKey(colour.next()))), control.tooltip());
        }
        assertEquals("voidcraft.shield_colour.blue", ShieldColourControl.nameKey(ShieldColour.BLUE));
    }

    @Test
    @DisplayName("negative: with no readout, or no SHIELDS detail in it, the colour is UNKNOWN and the control inert")
    void unknownWithoutAReportedColour() {
        BridgeReadoutProjection omittedTactical = TacticalFixtures.readout(
                TacticalStationProjection.omitted(), AlertLevel.NOMINAL, List.of());
        for (Optional<BridgeReadoutProjection> readout : List.of(
                Optional.<BridgeReadoutProjection>empty(),
                Optional.of(omittedTactical),
                Optional.of(BridgeReadoutProjection.omitted()))) {
            ShieldColourControl control = ShieldColourControl.of(readout);
            assertTrue(control.current().isEmpty(), readout.toString());
            assertTrue(control.offered().isEmpty(), "an unreported colour offers nothing to send");
            assertEquals(ConsoleText.of(ShieldColourControl.LABEL_KEY,
                    ConsoleText.of(ShieldColourControl.UNKNOWN_KEY)), control.label());
            assertEquals(ConsoleText.of(ShieldColourControl.TOOLTIP_UNKNOWN_KEY), control.tooltip());
        }
    }
}
