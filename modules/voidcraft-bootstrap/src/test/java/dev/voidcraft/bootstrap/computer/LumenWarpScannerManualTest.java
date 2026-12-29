package dev.voidcraft.bootstrap.computer;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.WarpScannerClasses;
import org.junit.jupiter.api.Test;

/** ADR-0186 B7: Lumen's manual explains the warp scanner and INTERCEPT, with the scanner table's own ranges. */
class LumenWarpScannerManualTest {

    @Test
    void theManualHasAWarpScannerTopicWithEveryClassRange() {
        assertTrue(LumenManual.topics().contains("warp_scanner"), LumenManual.topics().toString());
        String text = LumenManual.text("warp_scanner");
        for (ComponentGrade grade : ComponentGrade.values()) {
            String km = WarpScannerClasses.rangeMetres(grade) / 1000 + " km";
            assertTrue(text.contains(km), grade + " " + km + " in: " + text);
        }
        assertTrue(text.contains("INTERCEPT"), text);
        assertTrue(text.contains("wake"), text);
    }
}
