package dev.voidcraft.contract.environment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #1055: the environment's presentation wire is strict both ways. */
class EnvironmentLookWireTest {

    private static EnvironmentLookWire.ShipLook look(boolean withScorch, int cells) {
        int[] scorch = new int[withScorch ? cells * 3 : 0];
        for (int i = 0; i < scorch.length; i++) {
            scorch[i] = 28_000_000 + i;
        }
        return new EnvironmentLookWire.ShipLook(42L, 640, new int[] {20, 20, 20, 900, 400, 20}, 700, 0f, -0.6f,
                0.8f, 3, scorch, withScorch);
    }

    @Test
    @DisplayName("ship looks round-trip, with and without the scorch list")
    void looksRoundTrip() {
        List<EnvironmentLookWire.ShipLook> looks = List.of(look(true, 5), look(false, 0));
        List<EnvironmentLookWire.ShipLook> decoded =
                EnvironmentLookWire.decodeLooks(EnvironmentLookWire.encodeLooks(looks));
        assertEquals(looks, decoded);
        assertEquals(5, decoded.get(0).scorchCount());
        assertArrayEquals(new int[] {20, 20, 20, 900, 400, 20}, decoded.get(1).faceCelsius());
        byte[] full = EnvironmentLookWire.encodeLooks(List.of(look(true, EnvironmentLookWire.MAX_SCORCH)));
        assertTrue(full.length <= EnvironmentLookWire.LOOK_BYTES);
    }

    @Test
    @DisplayName("a crew look round-trips at its fixed size")
    void crewRoundTrip() {
        EnvironmentLookWire.CrewLook crew = new EnvironmentLookWire.CrewLook(2_400, 2, 1_800, 650, -1f, 0f, 0f, 55f);
        byte[] bytes = EnvironmentLookWire.encodeCrew(crew);
        assertEquals(EnvironmentLookWire.CREW_BYTES, bytes.length);
        assertEquals(crew, EnvironmentLookWire.decodeCrew(bytes));
        assertEquals(EnvironmentLookWire.CrewLook.NONE,
                EnvironmentLookWire.decodeCrew(EnvironmentLookWire.encodeCrew(EnvironmentLookWire.CrewLook.NONE)));
    }

    @Test
    @DisplayName("malformed packets are refused, never half-read")
    void malformedRefused() {
        byte[] good = EnvironmentLookWire.encodeLooks(List.of(look(true, 2)));
        byte[] trailing = java.util.Arrays.copyOf(good, good.length + 1);
        assertThrows(IllegalArgumentException.class, () -> EnvironmentLookWire.decodeLooks(trailing));
        byte[] truncated = java.util.Arrays.copyOf(good, good.length - 3);
        assertThrows(IllegalArgumentException.class, () -> EnvironmentLookWire.decodeLooks(truncated));
        byte[] wrongVersion = good.clone();
        wrongVersion[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> EnvironmentLookWire.decodeLooks(wrongVersion));
        assertThrows(IllegalArgumentException.class, () -> EnvironmentLookWire.decodeCrew(new byte[3]));
        assertThrows(IllegalArgumentException.class, () -> EnvironmentLookWire.encodeLooks(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new EnvironmentLookWire.ShipLook(1L, 20,
                new int[] {20, 20, 20}, 0, 0f, 0f, 0f, 0, new int[0], false));
        assertThrows(IllegalArgumentException.class, () -> new EnvironmentLookWire.ShipLook(1L, 20,
                new int[6], 1_200, 0f, 0f, 0f, 0, new int[0], false));
        assertThrows(IllegalArgumentException.class, () -> new EnvironmentLookWire.CrewLook(-1, 0, 0, 0, 0f, 0f,
                0f, 0f));
    }
}
