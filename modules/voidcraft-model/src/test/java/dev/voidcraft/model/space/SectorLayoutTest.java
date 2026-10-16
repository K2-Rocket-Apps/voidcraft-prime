package dev.voidcraft.model.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The sector lattice: exact, symmetric, bounded, and total.
 *
 * <p>"Total" is the property the rest of ADR-0025 rests on — every point inside the envelope
 * belongs to exactly one sector, and every sector's centre maps back to itself. A partition that
 * left a seam would put a ship in no sector at a boundary, which is precisely where a transition
 * happens.
 */
class SectorLayoutTest {

    private final SectorLayout layout = SectorLayout.standard();

    @Nested
    @DisplayName("configuration")
    class Configuration {

        @Test
        @DisplayName("the standard layout is 13 sectors on a side inside a 6.5e6 m envelope")
        void standard() {
            assertEquals(1_000_000L, layout.spanMetres());
            assertEquals(6, layout.maxIndexMagnitude());
            assertEquals(2, layout.maxNeighbourhoodRadius());
            assertEquals(6_500_000L, layout.envelopeMetres());
            assertEquals(500_000L, layout.halfSpanMetres());
        }

        @Test
        @DisplayName("four envelopes fit inside Minecraft's own coordinate limit")
        void envelopeIsFarInsideMinecraft() {
            assertTrue(layout.envelopeMetres() <= SectorLayout.MAX_ENVELOPE_METRES);
            assertTrue(SectorLayout.MAX_ENVELOPE_METRES * 4 <= 29_999_984L,
                    "the limit is 29,999,984 m, and an earlier 7,500,000 m cap missed it by 16");
        }

        @Test
        @DisplayName("an envelope past the limit is refused where it is configured")
        void oversizedEnvelopeRefused() {
            assertThrows(IllegalArgumentException.class,
                    () -> new SectorLayout(1_000_000L, 100, 2));
        }

        @Test
        @DisplayName("an odd span is refused because half of it must be an exact integer")
        void oddSpanRefused() {
            assertThrows(IllegalArgumentException.class, () -> new SectorLayout(999_999L, 1, 1));
        }

        @Test
        @DisplayName("a radius above the hard cap is refused")
        void oversizedRadiusRefused() {
            assertThrows(IllegalArgumentException.class,
                    () -> new SectorLayout(1_000_000L, 3, SectorLayout.MAX_RADIUS + 1));
        }

        @Test
        @DisplayName("a non-positive span is refused")
        void nonPositiveSpanRefused() {
            assertThrows(IllegalArgumentException.class, () -> new SectorLayout(0L, 1, 1));
        }

        @Test
        @DisplayName("a span whose envelope overflows a long is refused, not wrapped past the cap")
        void overflowingEnvelopeRefused() {
            // Without Math.multiplyExact this wraps to a negative envelope, passes the <= cap
            // check, and hands out sector centres near -9.2e18. A review found it.
            assertThrows(IllegalArgumentException.class,
                    () -> new SectorLayout(4_611_686_018_427_387_904L, 2, 0));
            assertThrows(IllegalArgumentException.class,
                    () -> new SectorLayout(Long.MAX_VALUE - 1, 1_000_000, 0));
        }
    }

    @Nested
    @DisplayName("point to sector")
    class PointToSector {

        @Test
        @DisplayName("the origin sector is centred on the dimension origin")
        void originSector() {
            assertEquals(new SectorIndex(0, 0, 0),
                    layout.sectorOf(WorldPoint.ORIGIN).orElseThrow());
            assertEquals(WorldPoint.ORIGIN, layout.centreOf(SectorIndex.ORIGIN).orElseThrow());
        }

        @Test
        @DisplayName("the boundary belongs to the sector above it, on both signs")
        void boundariesAreHalfOpen() {
            // Sector 0 covers [-500000, +500000). Sector 1 covers [500000, 1500000).
            assertEquals(0, layout.sectorOf(new WorldPoint(499_999.9, 0, 0)).orElseThrow().x());
            assertEquals(1, layout.sectorOf(new WorldPoint(500_000.0, 0, 0)).orElseThrow().x());
            assertEquals(0, layout.sectorOf(new WorldPoint(-500_000.0, 0, 0)).orElseThrow().x());
            assertEquals(-1, layout.sectorOf(new WorldPoint(-500_000.1, 0, 0)).orElseThrow().x());
        }

        @Test
        @DisplayName("every sector centre round-trips to its own index")
        void centresRoundTrip() {
            for (int x = -6; x <= 6; x++) {
                for (int y = -6; y <= 6; y++) {
                    for (int z = -6; z <= 6; z++) {
                        SectorIndex index = new SectorIndex(x, y, z);
                        WorldPoint centre = layout.centreOf(index).orElseThrow();
                        assertEquals(index, layout.sectorOf(centre).orElseThrow(),
                                "centre of " + index);
                    }
                }
            }
        }

        @Test
        @DisplayName("the partition is total: no point inside the envelope is unclaimed")
        void partitionIsTotal() {
            for (long metres = -6_500_000L; metres < 6_500_000L; metres += 12_345L) {
                WorldPoint point = new WorldPoint(metres, 0, 0);
                assertTrue(layout.sectorOf(point).isAvailable(), "unclaimed " + metres);
            }
        }

        @Test
        @DisplayName("the envelope edges are refused, upper exclusive and lower inclusive")
        void envelopeEdges() {
            assertTrue(layout.sectorOf(new WorldPoint(-6_500_000.0, 0, 0)).isAvailable());
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    layout.sectorOf(new WorldPoint(6_500_000.0, 0, 0))
                            .fault().orElseThrow().code());
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    layout.sectorOf(new WorldPoint(-6_500_000.1, 0, 0))
                            .fault().orElseThrow().code());
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    layout.sectorOf(new WorldPoint(0, 30_000_000.0, 0))
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an index the layout does not have has no centre")
        void unknownIndexHasNoCentre() {
            assertFalse(layout.containsIndex(new SectorIndex(7, 0, 0)));
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    layout.centreOf(new SectorIndex(7, 0, 0)).fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("neighbourhood")
    class Neighbourhood {

        @Test
        @DisplayName("radius two about an interior sector is exactly 125 sectors")
        void interiorNeighbourhood() {
            List<SectorIndex> around =
                    layout.neighbourhood(SectorIndex.ORIGIN, 2).orElseThrow();
            assertEquals(125, around.size());
            assertEquals(125, new HashSet<>(around).size());
            for (SectorIndex index : around) {
                assertTrue(index.chebyshevDistanceTo(SectorIndex.ORIGIN) <= 2);
            }
        }

        @Test
        @DisplayName("radius zero is the sector itself")
        void radiusZero() {
            assertEquals(List.of(SectorIndex.ORIGIN),
                    layout.neighbourhood(SectorIndex.ORIGIN, 0).orElseThrow());
        }

        @Test
        @DisplayName("a corner neighbourhood is clamped to the lattice, not wrapped")
        void cornerIsClamped() {
            List<SectorIndex> around =
                    layout.neighbourhood(new SectorIndex(6, 6, 6), 2).orElseThrow();
            assertEquals(27, around.size());
            for (SectorIndex index : around) {
                assertTrue(layout.containsIndex(index), "escaped the lattice: " + index);
            }
        }

        @Test
        @DisplayName("the order is deterministic, so two servers build the same interest set")
        void orderIsDeterministic() {
            assertEquals(layout.neighbourhood(new SectorIndex(1, 2, 3), 2).orElseThrow(),
                    layout.neighbourhood(new SectorIndex(1, 2, 3), 2).orElseThrow());
            List<SectorIndex> around =
                    layout.neighbourhood(new SectorIndex(1, 2, 3), 1).orElseThrow();
            assertEquals(new SectorIndex(0, 1, 2), around.get(0));
            assertEquals(new SectorIndex(2, 3, 4), around.get(around.size() - 1));
        }

        @Test
        @DisplayName("a radius past the configured maximum is refused, not silently clamped")
        void oversizedRadiusRefused() {
            assertEquals(SpaceFaultCode.RADIUS_TOO_LARGE,
                    layout.neighbourhood(SectorIndex.ORIGIN, 3).fault().orElseThrow().code());
            assertEquals(SpaceFaultCode.RADIUS_TOO_LARGE,
                    layout.neighbourhood(SectorIndex.ORIGIN, -1).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an unknown centre is refused before any expansion happens")
        void unknownCentreRefused() {
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    layout.neighbourhood(new SectorIndex(0, 99, 0), 1)
                            .fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("sector index")
    class Index {

        @Test
        @DisplayName("Chebyshev distance is the largest per-axis difference")
        void chebyshev() {
            assertEquals(0L, SectorIndex.ORIGIN.chebyshevDistanceTo(SectorIndex.ORIGIN));
            assertEquals(5L, new SectorIndex(1, -5, 2).chebyshevDistanceTo(SectorIndex.ORIGIN));
            assertEquals(5L, SectorIndex.ORIGIN.chebyshevDistanceTo(new SectorIndex(1, -5, 2)));
        }

        @Test
        @DisplayName("distance across the whole integer range does not overflow")
        void chebyshevDoesNotOverflow() {
            SectorIndex low = new SectorIndex(Integer.MIN_VALUE, 0, 0);
            SectorIndex high = new SectorIndex(Integer.MAX_VALUE, 0, 0);
            assertEquals(4_294_967_295L, low.chebyshevDistanceTo(high),
                    "an int result would have wrapped this to -1");
        }
    }

    @Nested
    @DisplayName("fault codes")
    class Faults {

        @Test
        @DisplayName("every code declares a handling class and none is unclassified")
        void everyCodeIsClassified() {
            Set<SpaceFaultCode> seen = new HashSet<>();
            for (SpaceFaultCode code : SpaceFaultCode.values()) {
                assertTrue(seen.add(code));
                assertTrue(code.faultClass() != null, code + " has no class");
            }
            assertEquals(seen.size(), SpaceFaultCode.values().length);
        }

        @Test
        @DisplayName("the code set is pinned by name, because a code nothing produces is a stub")
        void codeSetIsPinned() {
            // A review found UNKNOWN_OBSERVER in this enum with no producer anywhere. Asserting
            // only that each code has a fault class could never have caught that; this can, because
            // adding a code without a producer means editing this line and having to justify it.
            assertEquals(
                    List.of("OUTSIDE_ENVELOPE", "RADIUS_TOO_LARGE", "SYSTEM_EXTENT_EXCEEDED",
                            "UNKNOWN_SYSTEM", "UNKNOWN_BODY", "DUPLICATE_KEY",
                            "ORBIT_PARENT_MISSING", "ORBIT_TOO_DEEP", "REGISTRY_FULL",
                            "SECTOR_AT_CAPACITY", "SAME_SECTOR", "TRANSITION_IN_PROGRESS",
                            "TRANSITION_UNKNOWN", "TRANSITION_STAGE_INVALID",
                            "RELOCATION_UNSUPPORTED", "SHIP_NOT_LOADED", "KEY_NOT_REPLICABLE",
                            // Issue #38: each has a producer in ContentCatalog (ADR-0109 D3).
                            "UNKNOWN_TYPE", "UNKNOWN_REGION", "ADDRESSABLE_OVER_BUDGET", "NOT_IN_SLAB",
                            // Issue #38: produced by ObjectPlanner.create for a generation this build lacks.
                            "GENERATION_UNSUPPORTED",
                            // Issue #38 slice 2: produced by ContentCatalog for a curated station or derelict
                            // too small for its design.
                            "RADIUS_BELOW_CLASS_MINIMUM",
                            // Issue #38 slice 3: produced by ContentCatalog for a distribution of a class that is
                            // not made of blocks, which only a curated entry can place.
                            "CLASS_NOT_DISTRIBUTABLE",
                            // Issue #415: produced by SlabBand.requireContainedIn (ADR-0113 D3).
                            "BAND_NOT_IN_DIMENSION",
                            // Issue #414: produced by ContentCatalog for a vessel that asks to be built.
                            "VESSEL_TOO_LARGE", "UNKNOWN_BLOCK", "SITE_OVERLAPS_CONTENT",
                            "VISUAL_OVERLAP"),
                    java.util.Arrays.stream(SpaceFaultCode.values()).map(Enum::name).toList());
        }

        @Test
        @DisplayName("a fault takes its class from its code, so the two cannot disagree")
        void faultClassComesFromTheCode() {
            SpaceFault fault = SpaceFault.of(SpaceFaultCode.SHIP_NOT_LOADED);
            assertEquals(SpaceFaultCode.SHIP_NOT_LOADED.faultClass(), fault.faultClass());
            assertTrue(fault.faultClass().isRetryable());
            assertFalse(SpaceFault.of(SpaceFaultCode.OUTSIDE_ENVELOPE, "x")
                    .faultClass().isRetryable());
        }
    }
}
