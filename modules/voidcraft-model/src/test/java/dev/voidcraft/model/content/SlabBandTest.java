package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ADR-0113 D2, D3: a band belongs to a placement generation, and a generation's band never changes. */
class SlabBandTest {

    @Test
    @DisplayName("G1 is exactly what slice 1 shipped: y -64 to 319, 384 m, centre 128, margin 4, radius ceiling 128")
    void g1IsWhatSliceOneShipped() {
        SlabBand band = SlabBand.G1;
        assertEquals(ObjectGeneration.G1, band.generation());
        assertEquals(-64, band.minY());
        assertEquals(384, band.height());
        assertEquals(320, band.maxYExclusive());
        assertEquals(128, band.centreY());
        assertEquals(4, band.edgeMarginMetres());
        assertEquals(128L, band.maxObjectRadiusMetres());
        assertEquals(68L, band.lowestCentreY(128));
        assertEquals(188L, band.highestCentreY(128));
    }

    @Test
    @DisplayName("G2 is 1,024 m about the same centre: y -384 to 639, centre 128, margin 4, radius ceiling 320")
    void g2() {
        SlabBand band = SlabBand.G2;
        assertEquals(ObjectGeneration.G2, band.generation());
        assertEquals(-384, band.minY());
        assertEquals(1_024, band.height());
        assertEquals(640, band.maxYExclusive());
        assertEquals(128, band.centreY());
        assertEquals(320L, band.maxObjectRadiusMetres());
        assertEquals(-60L, band.lowestCentreY(320));
        assertEquals(316L, band.highestCentreY(320));
    }

    @Test
    @DisplayName("the two bands share a centre and G1 lies inside G2, so a G1 world fits a G2 dimension")
    void g1LiesInsideG2() {
        assertEquals(SlabBand.G1.centreY(), SlabBand.G2.centreY());
        assertTrue(SlabBand.G1.minY() >= SlabBand.G2.minY());
        assertTrue(SlabBand.G1.maxYExclusive() <= SlabBand.G2.maxYExclusive());
        assertTrue(SlabBand.G1.containedIn(SlabBand.G2.minY(), SlabBand.G2.maxYExclusive()));
    }

    @Test
    @DisplayName("every band holds an object of its own ceiling radius with its margins")
    void everyBandHoldsItsCeiling() {
        for (SlabBand band : List.of(SlabBand.G1, SlabBand.G2)) {
            assertTrue(2 * band.maxObjectRadiusMetres() + 2L * band.edgeMarginMetres() <= band.height(),
                    band.describe());
            assertTrue(band.lowestCentreY(band.maxObjectRadiusMetres())
                    <= band.highestCentreY(band.maxObjectRadiusMetres()), band.describe());
        }
    }

    @Nested
    @DisplayName("generation lookup")
    class Lookup {

        @Test
        @DisplayName("forGeneration answers for exactly the generations ObjectGeneration supports")
        void agreesWithObjectGeneration() {
            for (int generation = -2; generation <= 5; generation++) {
                assertEquals(ObjectGeneration.isSupported(generation), SlabBand.forGeneration(generation).isPresent(),
                        "generation " + generation);
            }
            assertEquals(Optional.of(SlabBand.G1), SlabBand.forGeneration(1));
            assertEquals(Optional.of(SlabBand.G2), SlabBand.forGeneration(2));
            assertEquals(SlabBand.forGeneration(ObjectGeneration.LATEST).orElseThrow(), SlabBand.G2);
        }

        @Test
        @DisplayName("the narrowest band is G1 and the widest is G2, and every band lies between them")
        void narrowestAndWidest() {
            assertEquals(SlabBand.G1, SlabBand.narrowest());
            assertEquals(SlabBand.G2, SlabBand.widest());
            for (int generation = 1; generation <= ObjectGeneration.LATEST; generation++) {
                SlabBand band = SlabBand.forGeneration(generation).orElseThrow();
                assertTrue(band.containedIn(SlabBand.widest().minY(), SlabBand.widest().maxYExclusive()));
                assertTrue(SlabBand.narrowest().containedIn(band.minY(), band.maxYExclusive()));
            }
        }
    }

    @Nested
    @DisplayName("fit against a dimension")
    class Fit {

        @Test
        @DisplayName("containedIn is exact at both ends")
        void exact() {
            assertTrue(SlabBand.G1.containedIn(-64, 320));
            assertFalse(SlabBand.G1.containedIn(-64, 319));
            assertFalse(SlabBand.G1.containedIn(-63, 320));
            assertTrue(SlabBand.G2.containedIn(-384, 640));
            assertFalse(SlabBand.G2.containedIn(-383, 640));
            assertFalse(SlabBand.G2.containedIn(-384, 639));
        }

        @Test
        @DisplayName("a G2 world on the old 384 m dimension is refused BAND_NOT_IN_DIMENSION, naming both ranges")
        void g2OnTheOldDimension() {
            SpaceResult<SlabBand> result = SlabBand.G2.requireContainedIn(-64, 320);
            assertFalse(result.isAvailable());
            assertEquals(SpaceFaultCode.BAND_NOT_IN_DIMENSION, result.fault().orElseThrow().code());
            String detail = result.fault().orElseThrow().detail().orElse("");
            assertTrue(detail.contains("generation 2") && detail.contains("-384") && detail.contains("639")
                    && detail.contains("-64") && detail.contains("319"), detail);
        }

        @Test
        @DisplayName("a G1 world fits the new dimension and the old one")
        void g1FitsBoth() {
            assertTrue(SlabBand.G1.requireContainedIn(-384, 640).isAvailable());
            assertTrue(SlabBand.G1.requireContainedIn(-64, 320).isAvailable());
        }
    }

    @Test
    @DisplayName("a band must be a dimension type Minecraft 1.20.1 accepts, and must hold its own ceiling")
    void invalidBandsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 1_000, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -60, 384, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 2_112, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -2_048, 1_024, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 384, 4, 190));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(0, -64, 384, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 8, 0, 1), "a band under 16 m");
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 384, -1, 100), "a negative margin");
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 384, 4, 0), "a radius under one metre");
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, 2_032, 16, 0, 1), "a top past 2,032");
    }
}
