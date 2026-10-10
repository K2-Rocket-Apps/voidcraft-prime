package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ContentRecordsTest {

    private static final CelestialKey KEY = new CelestialKey("voidcraft", "thing");

    @Nested
    @DisplayName("disc regions")
    class Regions {

        @Test
        @DisplayName("a radius from one metre to 200 km is accepted and anything else is refused")
        void radius() {
            assertThrows(IllegalArgumentException.class, () -> new DiscRegion(KEY, 0, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> new DiscRegion(KEY, 0, 0, -5));
            assertThrows(IllegalArgumentException.class,
                    () -> new DiscRegion(KEY, 0, 0, DiscRegion.MAX_RADIUS_METRES + 1));
            assertDoesNotThrow(() -> new DiscRegion(KEY, -150_000, 99, 1));
            assertDoesNotThrow(() -> new DiscRegion(KEY, 0, 0, DiscRegion.MAX_RADIUS_METRES));
            assertEquals(200_000, DiscRegion.MAX_RADIUS_METRES);
        }
    }

    @Nested
    @DisplayName("space objects")
    class Objects {

        @Test
        @DisplayName("an object keeps its fields, and generation zero means curated")
        void fields() {
            SpaceObject object = new SpaceObject(KEY, KEY, ContentClass.ASTEROID,
                    new WorldPoint(1.5, 2.5, 3.5), 12, 99L, 0);
            assertEquals(12, object.radiusMetres());
            assertEquals(0, object.generation());
            assertEquals(new WorldPoint(1.5, 2.5, 3.5), object.position());
        }

        @Test
        @DisplayName("a non-positive radius and a negative generation are refused")
        void bounds() {
            WorldPoint at = new WorldPoint(0, 0, 0);
            assertThrows(IllegalArgumentException.class,
                    () -> new SpaceObject(KEY, KEY, ContentClass.ASTEROID, at, 0, 1L, 1));
            assertThrows(IllegalArgumentException.class,
                    () -> new SpaceObject(KEY, KEY, ContentClass.ASTEROID, at, 5, 1L, -1));
        }
    }

    @Nested
    @DisplayName("limits")
    class Limits {

        @Test
        @DisplayName("the standard limits are the ADR's defaults")
        void standard() {
            ContentLimits limits = ContentLimits.standard();
            assertEquals(256, limits.maxTypes());
            assertEquals(1_024, limits.maxRegions());
            assertEquals(2_048, limits.maxDistributions());
            assertEquals(4_096, limits.maxCurated());
            assertEquals(100_000L, limits.maxAddressableObjects());
            assertEquals(64, limits.projectedPerObserver());
            assertEquals(8_192, limits.plannedCellCache());
            assertEquals(4_096, limits.cellsPerQuery());
            assertEquals(32, limits.maxActiveObjects());
            assertEquals(2_048, limits.realizationBlocksPerTick());
            assertEquals(192, limits.activationRangeMetres());
            assertEquals(512, limits.ticketedChunks());
            assertEquals(65_536, limits.durableStateRecords());
            assertEquals(32, limits.maxVessels());
            assertEquals(20_000, limits.nakedEyeRangeMetres());
        }

        @Test
        @DisplayName("the two slice 3 caps have their ceilings, and each refuses zero and a value past its ceiling")
        void slice3Ceilings() {
            assertEquals(256, ContentLimits.CEILING_VESSELS);
            assertEquals(100_000, ContentLimits.CEILING_NAKED_EYE_RANGE_METRES);
            for (int cap = 0; cap < 2; cap++) {
                int which = cap;
                int[] ceilings = {ContentLimits.CEILING_VESSELS, ContentLimits.CEILING_NAKED_EYE_RANGE_METRES};
                assertDoesNotThrow(() -> slice3(which, ceilings[which]));
                assertThrows(IllegalArgumentException.class, () -> slice3(which, 0));
                assertThrows(IllegalArgumentException.class, () -> slice3(which, -5));
                assertThrows(IllegalArgumentException.class, () -> slice3(which, ceilings[which] + 1));
            }
        }

        @Test
        @DisplayName("the three vessel-spawning caps default to 8, 25,000 and 2,048, and each refuses zero and a "
                + "value past its ceiling")
        void vesselSpawnCaps() {
            ContentLimits standard = ContentLimits.standard();
            assertEquals(8, standard.maxSpawnedVessels());
            assertEquals(25_000, standard.maxVesselBlocks());
            assertEquals(2_048, standard.vesselBlocksPerTick());
            assertEquals(32, ContentLimits.CEILING_SPAWNED_VESSELS);
            assertEquals(25_000, ContentLimits.CEILING_VESSEL_BLOCKS);
            assertEquals(4_096, ContentLimits.CEILING_VESSEL_BLOCKS_PER_TICK);
            int[] ceilings = {ContentLimits.CEILING_SPAWNED_VESSELS, ContentLimits.CEILING_VESSEL_BLOCKS,
                ContentLimits.CEILING_VESSEL_BLOCKS_PER_TICK};
            for (int cap = 0; cap < 3; cap++) {
                int which = cap;
                assertDoesNotThrow(() -> vesselCaps(which, ceilings[which]));
                assertThrows(IllegalArgumentException.class, () -> vesselCaps(which, 0));
                assertThrows(IllegalArgumentException.class, () -> vesselCaps(which, ceilings[which] + 1));
            }
        }

        private ContentLimits vesselCaps(int which, int value) {
            ContentLimits base = ContentLimits.standard();
            int[] caps = {base.maxSpawnedVessels(), base.maxVesselBlocks(), base.vesselBlocksPerTick()};
            caps[which] = value;
            return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(),
                    base.maxCurated(), base.maxAddressableObjects(), base.projectedPerObserver(),
                    base.plannedCellCache(), base.cellsPerQuery(), base.maxActiveObjects(),
                    base.realizationBlocksPerTick(), base.activationRangeMetres(), base.ticketedChunks(),
                    base.durableStateRecords(), base.maxVessels(), base.nakedEyeRangeMetres(), caps[0], caps[1],
                    caps[2]);
        }

        @Test
        @DisplayName("the slice 2 constructor carries the two slice 3 caps at their defaults")
        void slice2Constructor() {
            ContentLimits base = ContentLimits.standard();
            ContentLimits slice2 = new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(),
                    base.maxCurated(), base.maxAddressableObjects(), base.projectedPerObserver(),
                    base.plannedCellCache(), base.cellsPerQuery(), base.maxActiveObjects(),
                    base.realizationBlocksPerTick(), base.activationRangeMetres(), base.ticketedChunks(),
                    base.durableStateRecords(), 32, 20_000);
            assertEquals(32, slice2.maxVessels());
            assertEquals(20_000, slice2.nakedEyeRangeMetres());
            assertEquals(base, slice2);
        }

        private ContentLimits slice3(int which, int value) {
            ContentLimits base = ContentLimits.standard();
            int[] caps = {base.maxVessels(), base.nakedEyeRangeMetres()};
            caps[which] = value;
            return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(),
                    base.maxCurated(), base.maxAddressableObjects(), base.projectedPerObserver(),
                    base.plannedCellCache(), base.cellsPerQuery(), base.maxActiveObjects(),
                    base.realizationBlocksPerTick(), base.activationRangeMetres(), base.ticketedChunks(),
                    base.durableStateRecords(), caps[0], caps[1]);
        }

        @Test
        @DisplayName("the slice 2 caps have the ADR's ceilings and each refuses zero and a value past its ceiling")
        void slice2Ceilings() {
            assertEquals(64, ContentLimits.CEILING_ACTIVE_OBJECTS);
            assertEquals(4_096, ContentLimits.CEILING_BLOCKS_PER_TICK);
            assertEquals(512, ContentLimits.CEILING_ACTIVATION_RANGE_METRES);
            assertEquals(2_048, ContentLimits.CEILING_TICKETED_CHUNKS);
            assertEquals(262_144, ContentLimits.CEILING_DURABLE_STATE_RECORDS);
            for (int cap = 0; cap < 5; cap++) {
                int which = cap;
                int[] ceilings = {ContentLimits.CEILING_ACTIVE_OBJECTS, ContentLimits.CEILING_BLOCKS_PER_TICK,
                    ContentLimits.CEILING_ACTIVATION_RANGE_METRES, ContentLimits.CEILING_TICKETED_CHUNKS,
                    ContentLimits.CEILING_DURABLE_STATE_RECORDS};
                assertDoesNotThrow(() -> slice2(which, ceilings[which]));
                assertThrows(IllegalArgumentException.class, () -> slice2(which, 0));
                assertThrows(IllegalArgumentException.class, () -> slice2(which, ceilings[which] + 1));
            }
        }

        private ContentLimits slice2(int which, int value) {
            ContentLimits base = ContentLimits.standard();
            int[] caps = {base.maxActiveObjects(), base.realizationBlocksPerTick(), base.activationRangeMetres(),
                base.ticketedChunks(), base.durableStateRecords()};
            caps[which] = value;
            return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(),
                    base.maxCurated(), base.maxAddressableObjects(), base.projectedPerObserver(),
                    base.plannedCellCache(), base.cellsPerQuery(), caps[0], caps[1], caps[2], caps[3], caps[4], 32,
                            20_000);
        }

        @Test
        @DisplayName("each cap refuses zero, a negative, and a value past its hard ceiling")
        void ceilings() {
            ContentLimits base = ContentLimits.standard();
            assertThrows(IllegalArgumentException.class, () -> withAddressable(base, 0));
            assertThrows(IllegalArgumentException.class, () -> withAddressable(base, -1));
            assertThrows(IllegalArgumentException.class,
                    () -> withAddressable(base, ContentLimits.CEILING_ADDRESSABLE_OBJECTS + 1));
            assertDoesNotThrow(() -> withAddressable(base, ContentLimits.CEILING_ADDRESSABLE_OBJECTS));
            assertEquals(250_000L, ContentLimits.CEILING_ADDRESSABLE_OBJECTS);
            // A review found 256 here was a setting that did nothing above 64: the interest manager takes
            // the lower of this and the LOD policy's cap. The ceiling is what an observer can be told.
            assertEquals(LodPolicy.standard().maxProjectedBodies(), ContentLimits.CEILING_PROJECTED_PER_OBSERVER);
            assertEquals(64, ContentLimits.CEILING_PROJECTED_PER_OBSERVER);
            assertEquals(65_536, ContentLimits.CEILING_PLANNED_CELL_CACHE);
            assertEquals(16_384, ContentLimits.CEILING_CELLS_PER_QUERY);
            assertThrows(IllegalArgumentException.class, () -> TestLimits.of(
                    256, 1_024, 2_048, 4_096, 100_000L,
                    ContentLimits.CEILING_PROJECTED_PER_OBSERVER + 1, 8_192, 4_096));
            assertThrows(IllegalArgumentException.class, () -> TestLimits.of(
                    256, 1_024, 2_048, 4_096, 100_000L, 64,
                    ContentLimits.CEILING_PLANNED_CELL_CACHE + 1, 4_096));
            assertThrows(IllegalArgumentException.class, () -> TestLimits.of(
                    256, 1_024, 2_048, 4_096, 100_000L, 64, 8_192,
                    ContentLimits.CEILING_CELLS_PER_QUERY + 1));
            assertThrows(IllegalArgumentException.class, () -> TestLimits.of(
                    0, 1_024, 2_048, 4_096, 100_000L, 64, 8_192, 4_096));
        }

        private ContentLimits withAddressable(ContentLimits base, long addressable) {
            return TestLimits.of(base.maxTypes(), base.maxRegions(), base.maxDistributions(),
                    base.maxCurated(), addressable, base.projectedPerObserver(), base.plannedCellCache(),
                    base.cellsPerQuery());
        }
    }

    @Nested
    @DisplayName("tuning")
    class Tuning {

        @Test
        @DisplayName("none() is a multiplier of 1000 and nothing disabled")
        void none() {
            ContentTuning none = ContentTuning.none();
            assertEquals(1_000, none.densityMultiplierPermille());
            assertTrue(none.disabledTypes().isEmpty());
        }

        @Test
        @DisplayName("the multiplier is 0 to 4000 and the disabled set is copied")
        void bounds() {
            assertDoesNotThrow(() -> new ContentTuning(0, Set.of()));
            assertDoesNotThrow(() -> new ContentTuning(4_000, Set.of()));
            assertThrows(IllegalArgumentException.class, () -> new ContentTuning(-1, Set.of()));
            assertThrows(IllegalArgumentException.class, () -> new ContentTuning(4_001, Set.of()));
            Set<CelestialKey> source = new java.util.HashSet<>(Set.of(KEY));
            ContentTuning tuning = new ContentTuning(1_000, source);
            source.clear();
            assertEquals(Set.of(KEY), tuning.disabledTypes());
        }
    }

    @Nested
    @DisplayName("contents")
    class Contents {

        @Test
        @DisplayName("empty() holds nothing and the standard limits")
        void empty() {
            ContentContents empty = ContentContents.empty();
            assertTrue(empty.systems().isEmpty());
            assertTrue(empty.bodies().isEmpty());
            assertTrue(empty.appearances().isEmpty());
            assertTrue(empty.types().isEmpty());
            assertTrue(empty.regions().isEmpty());
            assertTrue(empty.distributions().isEmpty());
            assertTrue(empty.curated().isEmpty());
            assertTrue(empty.vessels().isEmpty());
            assertEquals(ContentTuning.none(), empty.tuning());
            assertEquals(ContentLimits.standard(), empty.limits());
        }

        @Test
        @DisplayName("the lists are defensively copied, so a later edit cannot change admitted content")
        void defensiveCopies() {
            List<DiscRegion> regions = new ArrayList<>(List.of(new DiscRegion(KEY, 0, 0, 10)));
            ContentContents contents = new ContentContents(List.of(), List.of(), java.util.Map.of(), List.of(),
                    regions, List.of(), List.of(), ContentTuning.none(), ContentLimits.standard());
            regions.clear();
            assertEquals(1, contents.regions().size());
            assertThrows(UnsupportedOperationException.class, () -> contents.regions().clear());
        }

        @Test
        @DisplayName("the vessels are copied too, and the nine-argument form holds none")
        void vessels() {
            List<VesselDeclaration> declared = new ArrayList<>(
                    List.of(new VesselDeclaration(KEY, dev.voidcraft.model.celestial.SkyAppearance.VESSEL_HULL)));
            ContentContents contents = new ContentContents(List.of(), List.of(), java.util.Map.of(), List.of(),
                    List.of(), List.of(), List.of(), ContentTuning.none(), ContentLimits.standard(), declared);
            declared.clear();
            assertEquals(1, contents.vessels().size());
            assertThrows(UnsupportedOperationException.class, () -> contents.vessels().clear());
            assertTrue(new ContentContents(List.of(), List.of(), java.util.Map.of(), List.of(), List.of(),
                    List.of(), List.of(), ContentTuning.none(), ContentLimits.standard()).vessels().isEmpty());
        }
    }
}
