package dev.voidcraft.client.assembly;

import static org.junit.jupiter.api.Assertions.assertTrue;
import dev.voidcraft.model.assembly.AssemblySummary;
import java.util.List;
import org.junit.jupiter.api.Test;

class AssemblyScreenModelTest {
    @Test void showsAllServerFieldsAndSeparatesReadiness() {
        var summary = new AssemblySummary("Shuttle", 12, 2, 3, 4, true, false, true, false,
                true, false, List.of("Add life support"));
        var lines = AssemblyScreenModel.lines(summary);
        assertTrue(lines.contains("Name: Shuttle"));
        assertTrue(lines.contains("Detected blocks: 12"));
        assertTrue(lines.contains("Footprint: 2 x 3 x 4"));
        assertTrue(lines.contains("Helm: Present    Engines: Missing"));
        assertTrue(lines.contains("Power: Present    Life support: Missing"));
        assertTrue(lines.contains("ASSEMBLY: Allowed"));
        assertTrue(lines.contains("FLIGHT: Not ready"));
        assertTrue(lines.contains("Add life support"));
    }
}
