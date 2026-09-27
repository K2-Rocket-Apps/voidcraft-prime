package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeReadoutPacket;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlBreachRow;
import dev.voidcraft.contract.bridge.DamageControlBulkheadRow;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.DamageControlUnpoweredRow;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.power.PowerShedReason;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0064's hardening of the bridge readout's Damage Control member: a damage plan's cause reference
 * may run to 256 characters and grows with every secondary, and one such string used to throw from
 * inside the projection and cost the seat its whole readout — ship condition included.
 */
class DamageControlReadoutWireTest {

    @Test
    @DisplayName("a 256-character cause reference is fitted, not refused, and the whole member round-trips")
    void longCauseIsFitted() {
        String cause = "weapon:beam:" + "x".repeat(230) + ":secondary:9:0";
        String fitted = DamageControlTaskContext.fit(cause);
        assertTrue(fitted.length() <= 32, fitted);
        assertEquals("unspecified", DamageControlTaskContext.fit("   "));

        DamageControlTaskProjection row = new DamageControlTaskProjection("REPAIR_HULL", 1, 2, 3, 1.0, fitted,
                List.of("repair:hull_seal"), List.of("physical:reach"), List.of("voidcraft:hull_sealer"),
                "UNKNOWN", "repair");
        DamageControlStationProjection sent = new DamageControlStationProjection(true, List.of(row), 3,
                List.of(new DamageControlBreachRow(1, 0, 2, false)), 9,
                List.of(new DamageControlBulkheadRow(0, 2, 4, false, BulkheadOutcome.AUTOMATIC_CLOSED)),
                List.of(new DamageControlUnpoweredRow("voidcraft:sensor/search_array", 1, 5, 22,
                        PowerShedReason.ISOLATED)), 2);
        BridgeReadoutProjection readout = readout(sent);
        assertEquals(readout, roundTrip(readout));
    }

    @Test
    @DisplayName("a readout whose Damage Control detail cannot be encoded still carries the ship's condition")
    void conditionSurvivesAnUnencodableMember() {
        BridgeReadoutProjection readout = readout(new DamageControlStationProjection(true, List.of()));
        BridgeReadoutPacket.Payload reduced = BridgeReadoutPacket.withoutDamageControl(
                BridgeReadoutPacket.Payload.readout(5L, readout)).orElseThrow();
        BridgeReadoutProjection received = reduced.readout().orElseThrow();
        assertEquals(AlertLevel.CRITICAL, received.alerts().shipLevel());
        assertFalse(received.damageControl().present(), "omitted, never a false 'no tasks'");
        assertEquals(received, roundTrip(received));
        assertTrue(BridgeReadoutPacket.withoutDamageControl(reduced).isEmpty(), "nothing further to shed");
    }

    private static BridgeReadoutProjection readout(DamageControlStationProjection damageControl) {
        return new BridgeReadoutProjection(true, 4L, new BridgeAlertProjection(true, AlertLevel.CRITICAL, List.of()),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(), List.of(), 0,
                ControlLeaseProjection.omitted(), TacticalStationProjection.omitted(),
                        ScienceStationProjection.omitted(),
                damageControl);
    }

    private static BridgeReadoutProjection roundTrip(BridgeReadoutProjection readout) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        BridgeReadoutPacket.write(buf, BridgeReadoutPacket.Payload.readout(5L, readout));
        return BridgeReadoutPacket.read(buf).readout().orElseThrow();
    }
}
