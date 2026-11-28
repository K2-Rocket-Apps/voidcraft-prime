package dev.voidcraft.model.assembly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class AssemblySummaryTest {
    @Test
    void codecPreservesDistinctAssemblyAndFlightReadiness() {
        var summary = new AssemblySummary("My Shuttle", 12, 4, 3, 5, true, false, true, false,
                true, false, List.of("Life support is missing."));
        assertEquals(summary, AssemblySummaryCodec.decode(AssemblySummaryCodec.encode(summary)));
        assertTrue(summary.assemblyAllowed());
        assertFalse(summary.flightReady());
        assertEquals(3, summary.status());
        assertEquals(2, new AssemblySummary("Ready", 1, 1, 1, 1, true, true, true, true,
                true, true, List.of()).status());
        assertEquals(3, new AssemblySummary("Caution", 1, 1, 1, 1, true, true, true, true,
                true, true, List.of("Caution")).status());
        assertEquals(4, new AssemblySummary("Blocked", 0, 0, 0, 0, false, false, false, false,
                false, false, List.of()).status());
    }

    @Test
    void rejectsInvalidNamesWithReasons() {
        assertTrue(AssemblyName.validate("My Shuttle-1").isEmpty());
        assertFalse(AssemblyName.validate("").isEmpty());
        assertFalse(AssemblyName.validate("x".repeat(65)).isEmpty());
        assertFalse(AssemblyName.validate("Ship\nName").isEmpty());
    }
}
