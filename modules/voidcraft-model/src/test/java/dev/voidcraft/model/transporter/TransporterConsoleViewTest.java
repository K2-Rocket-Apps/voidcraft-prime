package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code voidcraft:transporter_view}'s wire form (ADR-0152 Amendment 3). */
class TransporterConsoleViewTest {

    private static TransporterConsoleView full() {
        List<TransporterConsoleView.Pad> pads = List.of(
                new TransporterConsoleView.Pad(4, 5, 14, -28, true, 1, true),
                new TransporterConsoleView.Pad(5, 5, 14, -26, false, 0, false));
        return new TransporterConsoleView(true, 3, ComponentGrade.CAPITAL, true, false,
                Optional.of(TransportStage.DEMATERIALIZING), 21, 1000, 420, ThermalAlarmLevel.WARNING, 0, -1, 893, 0,
                -1, pads, Optional.of(TransportFaultCode.NO_PASSENGER), 12, 7, 1, 2, 41);
    }

    @Test
    @DisplayName("every field survives a round trip, and so does the unbound view")
    void roundTrip() {
        assertEquals(full(), TransporterConsoleView.decode(full().encode()));
        assertEquals(TransporterConsoleView.UNBOUND,
                TransporterConsoleView.decode(TransporterConsoleView.UNBOUND.encode()));
        assertTrue(full().encode().length <= TransporterConsoleView.MAX_BYTES);
    }

    @Test
    @DisplayName("a truncated, extended, oversized or other-version payload is refused")
    void refusals() {
        byte[] bytes = full().encode();
        assertThrows(IllegalArgumentException.class,
                () -> TransporterConsoleView.decode(Arrays.copyOf(bytes, bytes.length - 3)));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterConsoleView.decode(Arrays.copyOf(bytes, bytes.length + 1)));
        byte[] other = bytes.clone();
        other[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> TransporterConsoleView.decode(other));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterConsoleView.decode(new byte[TransporterConsoleView.MAX_BYTES + 1]));
    }

    @Test
    @DisplayName("a view of seventeen pads, or a source index past the list, cannot be built")
    void bounds() {
        List<TransporterConsoleView.Pad> many = java.util.Collections.nCopies(17,
                new TransporterConsoleView.Pad(1, 0, 0, 0, true, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new TransporterConsoleView(true, 1, ComponentGrade.LIGHT,
                true, false, Optional.empty(), -1, 0, 0, ThermalAlarmLevel.NOMINAL, 0, -1, 0, -1, -1, many,
                Optional.empty(), 0, 0, -1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new TransporterConsoleView(true, 1, ComponentGrade.LIGHT,
                true, false, Optional.empty(), -1, 0, 0, ThermalAlarmLevel.NOMINAL, 0, -1, 0, 2, -1, List.of(),
                Optional.empty(), 0, 0, -1, 0, 0));
    }
}
