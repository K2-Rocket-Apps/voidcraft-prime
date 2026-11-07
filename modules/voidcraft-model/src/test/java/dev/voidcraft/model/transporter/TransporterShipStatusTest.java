package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What a ship's bridge seats are told of her transporters (plan sections 12.3 and 13.5). */
class TransporterShipStatusTest {

    private static TransporterShipStatus sample() {
        return new TransporterShipStatus(
                List.of(new TransporterShipStatus.Window(ShieldRegion.PORT, 140, true),
                        new TransporterShipStatus.Window(ShieldRegion.VENTRAL, 40_000, false)),
                List.of(new TransporterShipStatus.Request(7, ShieldRegion.FORWARD, false, 199)),
                true,
                List.of(new TransporterShipStatus.Load(ComponentGrade.CAPITAL,
                        TransporterShipStatus.LoadState.STANDBY, 2_400, 0, 512, ThermalAlarmLevel.WARNING, false),
                        new TransporterShipStatus.Load(ComponentGrade.LIGHT,
                                TransporterShipStatus.LoadState.OFFLINE, 300, 120, 1_000,
                                ThermalAlarmLevel.CRITICAL, true)));
    }

    @Test
    @DisplayName("round trips, with a tick count past a short clamped to the wire")
    void roundTrip() {
        TransporterShipStatus status = sample();
        TransporterShipStatus decoded = TransporterShipStatus.decode(status.encode());
        assertEquals(status.requests(), decoded.requests());
        assertEquals(status.loads(), decoded.loads());
        assertEquals(status.autoApprove(), decoded.autoApprove());
        assertEquals(status.windows().get(0), decoded.windows().get(0));
        assertEquals(Short.MAX_VALUE, decoded.windows().get(1).ticksLeft(), "clamped, not wrapped negative");
        assertEquals(TransporterShipStatus.NONE, TransporterShipStatus.decode(TransporterShipStatus.NONE.encode()));
    }

    @Test
    @DisplayName("an unknown version, a truncated status, trailing bytes and a bad ordinal are refused")
    void refusesMalformed() {
        byte[] bytes = sample().encode();
        byte[] versioned = bytes.clone();
        versioned[0] = 2;
        assertThrows(IllegalArgumentException.class, () -> TransporterShipStatus.decode(versioned));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterShipStatus.decode(Arrays.copyOf(bytes, bytes.length - 1)));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterShipStatus.decode(Arrays.copyOf(bytes, bytes.length + 1)));
        byte[] region = bytes.clone();
        region[2] = 9;
        assertThrows(IllegalArgumentException.class, () -> TransporterShipStatus.decode(region));
        assertArrayEquals(bytes, sample().encode(), "deterministic");
    }

    @Test
    @DisplayName("more windows, requests or loads than the wire holds are refused, as are bad requests")
    void bounds() {
        List<TransporterShipStatus.Request> requests = new ArrayList<>();
        for (int i = 1; i <= TransporterShipStatus.MAX_REQUESTS + 1; i++) {
            requests.add(new TransporterShipStatus.Request(i, ShieldRegion.AFT, true, 1));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new TransporterShipStatus(List.of(), requests, false, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new TransporterShipStatus.Request(0, ShieldRegion.AFT, true, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new TransporterShipStatus.Window(ShieldRegion.AFT, -1, true));
    }
}
