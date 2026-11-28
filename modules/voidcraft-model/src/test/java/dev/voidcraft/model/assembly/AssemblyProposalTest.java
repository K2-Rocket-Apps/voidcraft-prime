package dev.voidcraft.model.assembly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;

class AssemblyProposalTest {
    @Test void invalidNameCannotChangeServerSummary() {
        var original = new AssemblySummary("New Ship", 0, 0, 0, 0, false, false, false, false,
                false, false, List.of("Unavailable"));
        var result = AssemblyProposal.rescan(original, "bad\nname");
        assertEquals(original, result.summary());
        assertFalse(result.reason().isEmpty());
    }
    @Test void validNameIsAppliedByServerToItsOwnSummary() {
        var original = new AssemblySummary("New Ship", 0, 0, 0, 0, false, false, false, false,
                false, false, List.of("Unavailable"));
        var result = AssemblyProposal.rescan(original, "Voyager");
        assertEquals("Voyager", result.summary().name());
        assertTrue(result.reason().isEmpty());
        assertEquals(original.warnings(), result.summary().warnings());
    }
}
