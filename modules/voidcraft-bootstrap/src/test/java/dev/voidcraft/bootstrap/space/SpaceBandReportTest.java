package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.content.SlabBand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SpaceBandReportTest {

    @Test
    @DisplayName("a G2 world on the taller dimension reports that it fits")
    void fits() {
        assertEquals("Voidcraft space band: generation=2 y=-384..639 (1024 m) dimension y=-384..639 fits=true",
                SpaceBandReport.line(SlabBand.G2, -384, 640));
    }

    @Test
    @DisplayName("a G1 world on the taller dimension fits, and says its own band")
    void g1OnTheTallerDimension() {
        assertEquals("Voidcraft space band: generation=1 y=-64..319 (384 m) dimension y=-384..639 fits=true",
                SpaceBandReport.line(SlabBand.G1, -384, 640));
    }

    @Test
    @DisplayName("a G2 world on the old dimension reports that it does not")
    void doesNotFit() {
        assertEquals("Voidcraft space band: generation=2 y=-384..639 (1024 m) dimension y=-64..319 fits=false",
                SpaceBandReport.line(SlabBand.G2, -64, 320));
    }
}
