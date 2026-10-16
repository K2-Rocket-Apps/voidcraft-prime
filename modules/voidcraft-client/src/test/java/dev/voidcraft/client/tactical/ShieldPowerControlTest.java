package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The Tactical console's shield ON/OFF control says and offers what the readout reports. */
class ShieldPowerControlTest {

    private static Optional<BridgeReadoutProjection> readoutWith(boolean... enabledByRegion) {
        List<TacticalStationProjection.ShieldRegionRow> rows = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            rows.add(new TacticalStationProjection.ShieldRegionRow(
                    region, 1000, enabledByRegion[region.ordinal()], false, 1000, 125, 0, PowerFeed.IDLE, 0));
        }
        return Optional.of(TacticalFixtures.readout(
                TacticalStationProjection.of(rows, ShieldColour.BLUE), AlertLevel.NOMINAL, List.of()));
    }

    private static boolean[] all(boolean value) {
        boolean[] states = new boolean[ShieldRegion.values().length];
        java.util.Arrays.fill(states, value);
        return states;
    }

    @Test
    @DisplayName("a raised shield reads SHIELD OFF and a press asks for it down")
    void raisedShieldOffersOff() {
        ShieldPowerControl control = ShieldPowerControl.of(readoutWith(all(true)));
        assertEquals(Optional.of(true), control.raised());
        assertEquals(Optional.of(false), control.offered());
        assertEquals(ConsoleText.of(ShieldPowerControl.OFF_LABEL_KEY), control.label());
        assertEquals(ConsoleText.of(ShieldPowerControl.OFF_TOOLTIP_KEY), control.tooltip());
    }

    @Test
    @DisplayName("a shield with every region down reads SHIELD ON and a press asks for it raised")
    void stoodDownShieldOffersOn() {
        ShieldPowerControl control = ShieldPowerControl.of(readoutWith(all(false)));
        assertEquals(Optional.of(false), control.raised());
        assertEquals(Optional.of(true), control.offered());
        assertEquals(ConsoleText.of(ShieldPowerControl.ON_LABEL_KEY), control.label());
        assertEquals(ConsoleText.of(ShieldPowerControl.ON_TOOLTIP_KEY), control.tooltip());
    }

    @Test
    @DisplayName("one raised region is enough to still offer OFF")
    void oneRaisedRegionStillOffersOff() {
        boolean[] states = all(false);
        states[ShieldRegion.FORWARD.ordinal()] = true;
        assertEquals(Optional.of(false), ShieldPowerControl.of(readoutWith(states)).offered());
    }

    @Test
    @DisplayName("negative: with no readout, or no SHIELDS detail in it, the control is inert")
    void inertWithoutAReportedShield() {
        BridgeReadoutProjection omittedTactical = TacticalFixtures.readout(
                TacticalStationProjection.omitted(), AlertLevel.NOMINAL, List.of());
        for (Optional<BridgeReadoutProjection> readout : List.of(
                Optional.<BridgeReadoutProjection>empty(),
                Optional.of(omittedTactical),
                Optional.of(BridgeReadoutProjection.omitted()))) {
            ShieldPowerControl control = ShieldPowerControl.of(readout);
            assertTrue(control.raised().isEmpty(), readout.toString());
            assertTrue(control.offered().isEmpty(), "an unreported shield offers nothing to send");
            assertEquals(ConsoleText.of(ShieldPowerControl.UNKNOWN_TOOLTIP_KEY), control.tooltip());
        }
    }
}
