package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** ADR-0136's typed cast: {@code <role>=<ship>} pairs and {@code at <x> <y> <z>}, and every malformed token named. */
class ScenarioCastArgumentsTest {

    @Test
    void nothingIsEveryDefaultHere() {
        ScenarioCastArguments.Parsed parsed = ScenarioCastArguments.parse("  ");

        assertEquals(Map.of(), parsed.cast());
        assertTrue(parsed.at().isEmpty());
    }

    @Test
    void pairsAreKeptInTheOrderTyped() {
        ScenarioCastArguments.Parsed parsed = ScenarioCastArguments.parse("tower=endeavour  shielded=halcyon");

        assertEquals(List.of("tower", "shielded"), List.copyOf(parsed.cast().keySet()));
        assertEquals("halcyon", parsed.cast().get("shielded"));
    }

    @Test
    void atNamesThePositionAnywhereAmongThePairs() {
        ScenarioCastArguments.Parsed parsed =
                ScenarioCastArguments.parse("fighter=strake at 10 -64 300 opponent=raider");

        assertArrayEquals(new int[] {10, -64, 300}, parsed.at().orElseThrow());
        assertEquals(Map.of("fighter", "strake", "opponent", "raider"), parsed.cast());
    }

    @Test
    void everyMalformedTokenIsRefusedByName() {
        for (String bad : List.of("tower", "tower=", "=tug", "Tower=tug", "tower=Tug", "tower=tug tower=endeavour",
                "at 1 2", "at 1 two 3", "at 1 2 3 at 4 5 6")) {
            DevCommandGatewayException refused = assertThrows(DevCommandGatewayException.class,
                    () -> ScenarioCastArguments.parse(bad), bad);
            assertTrue(!refused.getMessage().isBlank(), bad);
        }
    }
}
