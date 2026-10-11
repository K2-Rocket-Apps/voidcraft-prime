package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D3: content is admitted element by element, a bad element is quarantined and reported, and
 * every cap is a number rather than a hope.
 */
class ContentCatalogTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static ContentType rock(String path) {
        return new ContentType(key(path), ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                OptionalLong.empty());
    }

    private static DiscRegion region(String path, long x, long z, long radius) {
        return new DiscRegion(key(path), x, z, radius);
    }

    private static Distribution distribution(String path, String region, String type, int density, int slots) {
        return new Distribution(key(path), key(region), key(type), density, slots, 11L);
    }

    private static CuratedObject curated(String path, String type, long x, long y, long z, long radius) {
        return new CuratedObject(key(path), key(type), x, y, z, radius);
    }

    private static ContentContents contents(List<ContentType> types, List<DiscRegion> regions,
            List<Distribution> distributions, List<CuratedObject> curated) {
        return new ContentContents(List.of(), List.of(), Map.of(), types, regions, distributions, curated,
                ContentTuning.none(), ContentLimits.standard());
    }

    private static ContentContents with(ContentContents base, ContentTuning tuning, ContentLimits limits) {
        return new ContentContents(base.systems(), base.bodies(), base.appearances(), base.types(),
                base.regions(), base.distributions(), base.curated(), tuning, limits);
    }

    private static ContentContents valid() {
        return contents(List.of(rock("rock")), List.of(region("belt", 3_600_000, 0, 25_000)),
                List.of(distribution("belt_rocks", "belt", "rock", 350, 4)),
                List.of(curated("first_rock", "rock", 150_300, 128, -200, 24)));
    }

    private static long expectedFor(long radius, int densityMilli, int multiplier) {
        double cells = Math.PI * radius * radius / (512.0 * 512.0);
        return (long) Math.floor(cells * densityMilli * multiplier / 1_000_000.0);
    }

    private static boolean refused(ContentCatalog.Admission admission, String kind, String path,
            SpaceFaultCode code) {
        return admission.refusals().stream().anyMatch(refusal -> refusal.kind().equals(kind)
                && refusal.key().equals(key(path)) && refusal.code() == code);
    }

    @Test
    @DisplayName("an empty catalog holds nothing, expects no objects and carries the standard limits")
    void emptyCatalog() {
        ContentCatalog empty = ContentCatalog.empty();
        assertTrue(empty.types().isEmpty());
        assertTrue(empty.regions().isEmpty());
        assertTrue(empty.distributions().isEmpty());
        assertTrue(empty.curated().isEmpty());
        assertEquals(0L, empty.addressableObjects());
        assertEquals(1_000, empty.densityMultiplierPermille());
        assertEquals(ContentLimits.standard(), empty.limits());
        assertEquals(ContentCatalog.empty().fingerprint(), empty.fingerprint());
    }

    @Nested
    @DisplayName("admission")
    class Admission {

        @Test
        @DisplayName("a valid pack admits everything and expects the hand-computed object count")
        void validPack() {
            ContentCatalog.Admission admission = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1);
            assertEquals(List.of(), admission.refusals());
            ContentCatalog catalog = admission.catalog();
            assertEquals(1, catalog.types().size());
            assertEquals(1, catalog.regions().size());
            assertEquals(1, catalog.distributions().size());
            assertEquals(1, catalog.curated().size());
            assertTrue(catalog.type(key("rock")).isPresent());
            assertTrue(catalog.region(key("belt")).isPresent());
            assertEquals(2_621L, catalog.addressableObjects());
            assertEquals(expectedFor(25_000, 350, 1_000), catalog.addressableObjects());
        }

        @Test
        @DisplayName("a key that cannot reach a client is refused for each kind of element")
        void notReplicable() {
            CelestialKey bad = new CelestialKey("voidcraft", "röck");
            ContentType badType = new ContentType(bad, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                    OptionalLong.empty());
            DiscRegion badRegion = new DiscRegion(bad, 0, 0, 10);
            ContentCatalog.Admission admission = ContentCatalog.admit(
                    contents(List.of(badType), List.of(badRegion), List.of(), List.of()), LAYOUT, SlabBand.G1);
            assertEquals(2, admission.refusals().size());
            assertTrue(admission.refusals().stream().allMatch(r -> r.code() == SpaceFaultCode.KEY_NOT_REPLICABLE));
            assertTrue(admission.catalog().types().isEmpty());
            assertTrue(admission.catalog().regions().isEmpty());
        }
    }

    @Nested
    @DisplayName("duplicates")
    class Duplicates {

        @Test
        @DisplayName("the first of two equal keys is admitted and the second refused, for every kind")
        void firstWins() {
            ContentContents contents = contents(
                    List.of(rock("rock"), rock("rock")),
                    List.of(region("belt", 3_600_000, 0, 1_000), region("belt", 0, 0, 5)),
                    List.of(distribution("d", "belt", "rock", 100, 1), distribution("d", "belt", "rock", 200, 2)),
                    List.of(curated("c", "rock", 0, 100, 0, 10), curated("c", "rock", 5, 100, 5, 12)));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "type", "rock", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "region", "belt", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "distribution", "d", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "curated", "c", SpaceFaultCode.DUPLICATE_KEY));
            assertEquals(1_000, admission.catalog().region(key("belt")).orElseThrow().radiusMetres());
            assertEquals(100, admission.catalog().distributions().get(0).densityMilli());
            assertEquals(10, admission.catalog().curated().get(0).radiusMetres());
        }

        @Test
        @DisplayName("a type and a region may share a key, because they are different kinds")
        void differentKindsDoNotCollide() {
            ContentContents contents = contents(List.of(rock("same")), List.of(region("same", 0, 0, 100)),
                    List.of(), List.of());
            assertEquals(List.of(), ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).refusals());
        }
    }

    @Nested
    @DisplayName("keys that name sky entries")
    class SkyKeys {

        private ContentContents withBody(ContentContents base, String bodyPath) {
            CelestialBody body = CelestialBody.anchored(key(bodyPath), CelestialKind.STAR, key("sol"),
                    CelestialPoint.ORIGIN, 696_000_000L);
            return new ContentContents(base.systems(), List.of(body), base.appearances(), base.types(),
                    base.regions(), base.distributions(), base.curated(), base.tuning(), base.limits());
        }

        @Test
        @DisplayName("a region or a curated object may not share a key with a registry body")
        void notABodyKey() {
            // A review found two sky entries could go out under one key, which merges two objects' identity
            // as soon as durable state is keyed by it.
            ContentContents contents = withBody(contents(List.of(rock("rock")),
                    List.of(region("sun", 0, 0, 100)), List.of(),
                    List.of(curated("sun", "rock", 5_000, 128, 0, 10))), "sun");
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "region", "sun", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "curated", "sun", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(admission.catalog().regions().isEmpty());
            assertTrue(admission.catalog().curated().isEmpty());
        }

        @Test
        @DisplayName("a curated object may not share a key with a region")
        void notARegionKey() {
            ContentContents contents = contents(List.of(rock("rock")), List.of(region("belt", 0, 0, 100)),
                    List.of(), List.of(curated("belt", "rock", 5_000, 128, 0, 10)));
            assertTrue(refused(ContentCatalog.admit(contents, LAYOUT, SlabBand.G1), "curated", "belt",
                    SpaceFaultCode.DUPLICATE_KEY));
        }

        @Test
        @DisplayName("a key shaped like a generated object's is reserved, for a region and a curated object")
        void notAProceduralShape() {
            ContentContents contents = contents(List.of(rock("rock")),
                    List.of(region("cradle_rocks/g1/293.0.1", 0, 0, 100)), List.of(),
                    List.of(curated("belt_rocks/g12/-4.5.0", "rock", 5_000, 128, 0, 10)));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "region", "cradle_rocks/g1/293.0.1", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "curated", "belt_rocks/g12/-4.5.0", SpaceFaultCode.DUPLICATE_KEY));
        }

        @Test
        @DisplayName("keys the registry holds that the contents do not declare are reserved too")
        void reservedByTheRegistry() {
            ContentContents contents = contents(List.of(rock("rock")), List.of(region("belt", 0, 0, 100)),
                    List.of(), List.of(curated("saved_only", "rock", 5_000, 128, 0, 10)));
            assertEquals(List.of(), ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).refusals(),
                    "nothing reserves it yet");
            ContentCatalog.Admission admission =
                    ContentCatalog.admit(contents, LAYOUT, Set.of(key("saved_only"), key("belt")), SlabBand.G1);
            assertTrue(refused(admission, "curated", "saved_only", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "region", "belt", SpaceFaultCode.DUPLICATE_KEY));
        }

        @Test
        @DisplayName("a type may still share a key with a body, because a type is not a sky entry")
        void aTypeIsNotASkyEntry() {
            ContentContents contents = withBody(contents(List.of(rock("sun")), List.of(), List.of(), List.of()),
                    "sun");
            assertEquals(List.of(), ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).refusals());
        }
    }

    @Nested
    @DisplayName("references")
    class References {

        @Test
        @DisplayName("a distribution naming an absent region or type is refused and its neighbours still admitted")
        void missingReferences() {
            ContentContents contents = contents(List.of(rock("rock")), List.of(region("belt", 3_600_000, 0, 1_000)),
                    List.of(distribution("no_region", "ghost", "rock", 100, 1),
                            distribution("no_type", "belt", "ghost", 100, 1),
                            distribution("fine", "belt", "rock", 100, 1)),
                    List.of(curated("no_type_rock", "ghost", 0, 100, 0, 10)));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "distribution", "no_region", SpaceFaultCode.UNKNOWN_REGION));
            assertTrue(refused(admission, "distribution", "no_type", SpaceFaultCode.UNKNOWN_TYPE));
            assertTrue(refused(admission, "curated", "no_type_rock", SpaceFaultCode.UNKNOWN_TYPE));
            assertEquals(List.of(key("fine")),
                    admission.catalog().distributions().stream().map(Distribution::key).toList());
            assertEquals(List.of(), admission.catalog().distributionsOf(key("ghost")));
        }

        @Test
        @DisplayName("distributionsOf returns only the admitted distributions of that region")
        void distributionsOfRegion() {
            ContentContents contents = contents(List.of(rock("rock")),
                    List.of(region("a", 3_600_000, 0, 1_000), region("b", -3_600_000, 0, 1_000)),
                    List.of(distribution("da", "a", "rock", 100, 1), distribution("db", "b", "rock", 100, 1)),
                    List.of());
            ContentCatalog catalog = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).catalog();
            assertEquals(List.of(key("da")),
                    catalog.distributionsOf(key("a")).stream().map(Distribution::key).toList());
        }
    }

    @Nested
    @DisplayName("bounds")
    class Bounds {

        @Test
        @DisplayName("a region that leaves the envelope is refused, and one that fits is admitted")
        void regionEnvelope() {
            ContentContents contents = contents(List.of(),
                    List.of(region("out", 6_400_000, 0, 200_000), region("edge", 6_300_000, 0, 200_000),
                            region("out_z", 0, -6_400_000, 200_000)),
                    List.of(), List.of());
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "region", "out", SpaceFaultCode.OUTSIDE_ENVELOPE));
            assertTrue(refused(admission, "region", "out_z", SpaceFaultCode.OUTSIDE_ENVELOPE));
            assertTrue(admission.catalog().region(key("edge")).isPresent());
        }

        @Test
        @DisplayName("a curated station or derelict below its class's minimum radius is refused, a rock of 1 m is not")
        void curatedBelowTheClassMinimum() {
            ContentType yard = new ContentType(new CelestialKey("voidcraft", "yard"),
                    ContentClass.STATION, 20, 40, SkyAppearance.STATION_STEEL, 4_000, OptionalLong.empty());
            ContentContents base = contents(List.of(new ContentType(new CelestialKey("voidcraft", "rock"),
                    ContentClass.ASTEROID, 1, 40, SkyAppearance.ROCK_DARK, 4_000, OptionalLong.empty()), yard),
                    List.of(), List.of(), List.of(
                            new CuratedObject(new CelestialKey("voidcraft", "small_yard"), yard.key(), 0, 100, 0, 15),
                            new CuratedObject(new CelestialKey("voidcraft", "ok_yard"), yard.key(), 500, 100, 0, 16),
                            new CuratedObject(new CelestialKey("voidcraft", "pebble"),
                                    new CelestialKey("voidcraft", "rock"), 900, 100, 0, 1)));
            ContentCatalog.Admission admission = ContentCatalog.admit(base, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "curated", "small_yard", SpaceFaultCode.RADIUS_BELOW_CLASS_MINIMUM));
            assertEquals(2, admission.catalog().curated().size());
            assertEquals(1, admission.refusals().size());
        }

        @Test
        @DisplayName("a curated object must sit inside the envelope and, with its radius and margin, the slab")
        void curatedPlacement() {
            ContentContents contents = contents(List.of(rock("rock")), List.of(), List.of(),
                    List.of(curated("high", "rock", 0, 300, 0, 40), curated("ok", "rock", 0, 128, 0, 40),
                            curated("lowest", "rock", 0, -20, 0, 40), curated("below", "rock", 0, -21, 0, 40),
                            curated("highest", "rock", 0, 276, 0, 40), curated("far", "rock", 7_000_000, 128, 0, 40)));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "curated", "high", SpaceFaultCode.NOT_IN_SLAB));
            assertTrue(refused(admission, "curated", "below", SpaceFaultCode.NOT_IN_SLAB));
            assertTrue(refused(admission, "curated", "far", SpaceFaultCode.OUTSIDE_ENVELOPE));
            assertEquals(List.of(key("ok"), key("lowest"), key("highest")),
                    admission.catalog().curated().stream().map(CuratedObject::key).toList());
        }
    }

    @Nested
    @DisplayName("the lattice's half-open edge and admission order")
    class EdgesAndOrder {

        @Test
        @DisplayName("a curated point at +envelope is outside, because no sector claims it, and -envelope is in")
        void curatedAtTheEnvelopeEdge() {
            long envelope = LAYOUT.envelopeMetres();
            ContentContents contents = contents(List.of(rock("rock")), List.of(), List.of(),
                    List.of(curated("upper", "rock", envelope, 128, 0, 10),
                            curated("lower", "rock", -envelope, 128, 0, 10),
                            curated("just_in", "rock", envelope - 1, 128, 0, 10)));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "curated", "upper", SpaceFaultCode.OUTSIDE_ENVELOPE));
            assertEquals(List.of(key("lower"), key("just_in")),
                    admission.catalog().curated().stream().map(CuratedObject::key).toList());
        }

        @Test
        @DisplayName("types() and regions() come back in the order they were admitted, not key order")
        void admissionOrderIsKept() {
            ContentContents contents = contents(List.of(rock("zeta"), rock("alpha"), rock("mid")),
                    List.of(region("zz", 3_600_000, 0, 10), region("aa", -3_600_000, 0, 10)), List.of(), List.of());
            ContentCatalog catalog = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).catalog();
            assertEquals(List.of(key("zeta"), key("alpha"), key("mid")),
                    catalog.types().stream().map(ContentType::key).toList());
            assertEquals(List.of(key("zz"), key("aa")),
                    catalog.regions().stream().map(DiscRegion::key).toList());
        }
    }

    @Nested
    @DisplayName("caps")
    class Caps {

        @Test
        @DisplayName("past a count cap an element is refused REGISTRY_FULL and the earlier ones stay")
        void countCaps() {
            ContentLimits limits = TestLimits.of(2, 1, 1, 1, 100_000L, 64, 8_192, 4_096);
            ContentContents contents = with(contents(
                    List.of(rock("a"), rock("b"), rock("c")),
                    List.of(region("r1", 3_600_000, 0, 1_000), region("r2", -3_600_000, 0, 1_000)),
                    List.of(distribution("d1", "r1", "a", 100, 1), distribution("d2", "r1", "a", 100, 1)),
                    List.of(curated("c1", "a", 0, 100, 0, 10), curated("c2", "a", 9, 100, 9, 10))),
                    ContentTuning.none(), limits);
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "type", "c", SpaceFaultCode.REGISTRY_FULL));
            assertTrue(refused(admission, "region", "r2", SpaceFaultCode.REGISTRY_FULL));
            assertTrue(refused(admission, "distribution", "d2", SpaceFaultCode.REGISTRY_FULL));
            assertTrue(refused(admission, "curated", "c2", SpaceFaultCode.REGISTRY_FULL));
            assertEquals(2, admission.catalog().types().size());
        }

        @Test
        @DisplayName("a distribution that would pass the addressable cap is refused and adds nothing")
        void addressableCap() {
            ContentLimits limits = TestLimits.of(256, 1_024, 2_048, 4_096, 3_000L, 64, 8_192, 4_096);
            ContentContents contents = with(contents(List.of(rock("rock")),
                    List.of(region("belt", 3_600_000, 0, 25_000)),
                    List.of(distribution("first", "belt", "rock", 350, 4),
                            distribution("second", "belt", "rock", 350, 4)),
                    List.of()), ContentTuning.none(), limits);
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "distribution", "second", SpaceFaultCode.ADDRESSABLE_OVER_BUDGET));
            assertEquals(2_621L, admission.catalog().addressableObjects());
            assertEquals(List.of(key("first")),
                    admission.catalog().distributions().stream().map(Distribution::key).toList());
        }
    }

    @Nested
    @DisplayName("tuning")
    class Tuning {

        @Test
        @DisplayName("the density multiplier scales the expected count")
        void multiplier() {
            ContentContents doubled = with(valid(), new ContentTuning(2_000, Set.of()), ContentLimits.standard());
            ContentCatalog catalog = ContentCatalog.admit(doubled, LAYOUT, SlabBand.G1).catalog();
            assertEquals(expectedFor(25_000, 350, 2_000), catalog.addressableObjects());
            assertEquals(2_000, catalog.densityMultiplierPermille());
        }

        @Test
        @DisplayName("a multiplier that pushes a cell past its slots is counted as the slots can hold, and matches "
                + "what is placed")
        void saturatedByTheMultiplier() {
            // A review found the estimate ignored the planner's per-slot ceiling. A distribution's own
            // density can never exceed its slots, but the operator's multiplier (up to 4x) can push it past:
            // 1,000 a cell over one slot, times 4, still places one object a cell, not four.
            ContentContents packed = with(contents(List.of(rock("rock")),
                    List.of(region("belt", 3_600_000, 0, 5_000)),
                    List.of(distribution("packed", "belt", "rock", 1_000, 1)), List.of()),
                    new ContentTuning(4_000, Set.of()), ContentLimits.standard());
            ContentCatalog catalog = ContentCatalog.admit(packed, LAYOUT, SlabBand.G1).catalog();
            long expected = (long) Math.floor(Math.PI * 5_000.0 * 5_000.0 / (512.0 * 512.0));
            assertEquals(expected, catalog.addressableObjects());

            ObjectPlanner planner = ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow();
            Distribution only = catalog.distributions().get(0);
            long placed = 0;
            for (int cx = ObjectPlanner.cellIndex(3_595_000.0); cx <= ObjectPlanner.cellIndex(3_605_000.0); cx++) {
                for (int cz = ObjectPlanner.cellIndex(-5_000.0); cz <= ObjectPlanner.cellIndex(5_000.0); cz++) {
                    placed += planner.planCell(only, cx, cz).size();
                }
            }
            assertTrue(Math.abs(placed - expected) <= expected * 0.15,
                    "the planner placed " + placed + " objects and the catalog expected " + expected);
        }

        @Test
        @DisplayName("a multiplier large enough to pass the cap refuses the distribution that would exceed it")
        void multiplierCountsAgainstTheCap() {
            ContentLimits limits = TestLimits.of(256, 1_024, 2_048, 4_096, 3_000L, 64, 8_192, 4_096);
            ContentContents doubled = with(valid(), new ContentTuning(2_000, Set.of()), limits);
            ContentCatalog.Admission admission = ContentCatalog.admit(doubled, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "distribution", "belt_rocks", SpaceFaultCode.ADDRESSABLE_OVER_BUDGET));
            assertEquals(0L, admission.catalog().addressableObjects());
        }

        @Test
        @DisplayName("a disabled type stays defined and flagged, and a distribution naming it is not refused")
        void disabledType() {
            ContentContents disabled = with(valid(), new ContentTuning(1_000, Set.of(key("rock"))),
                    ContentLimits.standard());
            ContentCatalog.Admission admission = ContentCatalog.admit(disabled, LAYOUT, SlabBand.G1);
            assertEquals(List.of(), admission.refusals());
            assertTrue(admission.catalog().type(key("rock")).isPresent());
            assertTrue(admission.catalog().isDisabled(key("rock")));
            assertFalse(admission.catalog().isDisabled(key("other")));
        }

        @Test
        @DisplayName("a multiplier of zero places nothing and refuses nothing")
        void zeroMultiplier() {
            ContentContents none = with(valid(), new ContentTuning(0, Set.of()), ContentLimits.standard());
            ContentCatalog.Admission admission = ContentCatalog.admit(none, LAYOUT, SlabBand.G1);
            assertEquals(List.of(), admission.refusals());
            assertEquals(0L, admission.catalog().addressableObjects());
        }
    }

    private static ContentType anomaly(String path) {
        return new ContentType(key(path), ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT, 8_000,
                OptionalLong.empty());
    }

    private static VesselDeclaration vessel(String path) {
        return new VesselDeclaration(key(path), SkyAppearance.VESSEL_HULL);
    }

    private static ContentContents withVessels(ContentContents base, List<VesselDeclaration> vessels) {
        return new ContentContents(base.systems(), base.bodies(), base.appearances(), base.types(), base.regions(),
                base.distributions(), base.curated(), base.tuning(), base.limits(), vessels);
    }

    private static ContentLimits vesselCap(int maxVessels) {
        ContentLimits base = ContentLimits.standard();
        return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(), base.maxCurated(),
                base.maxAddressableObjects(), base.projectedPerObserver(), base.plannedCellCache(),
                base.cellsPerQuery(), base.maxActiveObjects(), base.realizationBlocksPerTick(),
                base.activationRangeMetres(), base.ticketedChunks(), base.durableStateRecords(), maxVessels,
                base.nakedEyeRangeMetres());
    }

    private static boolean refusedAs(ContentCatalog.Admission admission, String kind, String path) {
        return admission.refusals().stream()
                .anyMatch(refusal -> refusal.kind().equals(kind) && refusal.key().equals(key(path)));
    }

    @Nested
    @DisplayName("anomalies (slice 3): not blocks, so not confined to the slab, and never placed procedurally")
    class Anomaly {

        @Test
        @DisplayName("a curated anomaly far above the slab is admitted, one outside the envelope is refused, and a "
                + "station at that height is still refused for the slab")
        void notConfinedToTheSlab() {
            ContentType station = new ContentType(key("station"), ContentClass.STATION, 28, 44,
                    SkyAppearance.STATION_STEEL, 8_000, OptionalLong.empty());
            ContentContents contents = contents(List.of(anomaly("ion"), station), List.of(), List.of(),
                    List.of(curated("high_current", "ion", 0, 5_000_000, 0, 96),
                            curated("low_current", "ion", 0, -5_000_000, 0, 96),
                            curated("beyond", "ion", 0, 7_000_000, 0, 96),
                            curated("high_station", "station", 0, 5_000_000, 0, 40)));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertEquals(List.of(key("high_current"), key("low_current")),
                    admission.catalog().curated().stream().map(CuratedObject::key).toList());
            assertTrue(refused(admission, "curated", "beyond", SpaceFaultCode.OUTSIDE_ENVELOPE));
            assertTrue(refused(admission, "curated", "high_station", SpaceFaultCode.NOT_IN_SLAB));
        }

        @Test
        @DisplayName("a distribution of an anomaly type is refused as not distributable, and a rock's is not")
        void notDistributable() {
            ContentContents contents = contents(List.of(anomaly("ion"), rock("rock")),
                    List.of(region("belt", 3_600_000, 0, 25_000)),
                    List.of(distribution("currents", "belt", "ion", 100, 1),
                            distribution("rocks", "belt", "rock", 350, 4)), List.of());
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "distribution", "currents", SpaceFaultCode.CLASS_NOT_DISTRIBUTABLE));
            assertFalse(refusedAs(admission, "distribution", "rocks"));
            assertEquals(List.of(key("rocks")),
                    admission.catalog().distributions().stream().map(Distribution::key).toList());
        }

        @Test
        @DisplayName("an anomaly adds nothing to the expected object count")
        void addsNothingAddressable() {
            ContentContents contents = contents(List.of(anomaly("ion")), List.of(), List.of(),
                    List.of(curated("current", "ion", 0, 128, 0, 96)));
            assertEquals(0L, ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).catalog().addressableObjects());
        }
    }

    @Nested
    @DisplayName("vessels (slice 3): declared keys a ship can be bound to")
    class Vessels {

        @Test
        @DisplayName("two vessels are admitted in order, and a repeat is refused DUPLICATE_KEY")
        void admittedInOrder() {
            ContentContents contents = withVessels(contents(List.of(), List.of(), List.of(), List.of()),
                    List.of(vessel("b"), vessel("a"), vessel("b")));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertEquals(List.of(key("b"), key("a")),
                    admission.catalog().vessels().stream().map(VesselDeclaration::key).toList());
            assertTrue(refused(admission, "vessel", "b", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(admission.catalog().vessel(key("a")).isPresent());
            assertTrue(admission.catalog().vessel(key("zzz")).isEmpty());
        }

        @Test
        @DisplayName("a vessel may not share a key with a registry body, a region, a curated object or the shape "
                + "reserved for generated objects")
        void keysAreSkyKeys() {
            CelestialBody sun = CelestialBody.anchored(key("sun"), CelestialKind.STAR, key("sol"),
                    new CelestialPoint(0, 0, 0), 1_000_000);
            ContentContents base = contents(List.of(rock("rock")), List.of(region("belt", 3_600_000, 0, 25_000)),
                    List.of(), List.of(curated("first_rock", "rock", 150_300, 128, -200, 24)));
            ContentContents contents = withVessels(new ContentContents(List.of(), List.of(sun), Map.of(),
                    base.types(), base.regions(), base.distributions(), base.curated(), base.tuning(),
                    base.limits()),
                    List.of(vessel("sun"), vessel("belt"), vessel("first_rock"), vessel("belt_rocks/g1/1.2.0"),
                            vessel("fine")));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(admission, "vessel", "sun", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "vessel", "belt", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "vessel", "first_rock", SpaceFaultCode.DUPLICATE_KEY));
            assertTrue(refused(admission, "vessel", "belt_rocks/g1/1.2.0", SpaceFaultCode.DUPLICATE_KEY));
            assertEquals(List.of(key("fine")),
                    admission.catalog().vessels().stream().map(VesselDeclaration::key).toList());
        }

        @Test
        @DisplayName("a key a client cannot be told about is refused KEY_NOT_REPLICABLE")
        void notReplicable() {
            ContentContents base = contents(List.of(), List.of(), List.of(), List.of());
            ContentContents contents = new ContentContents(base.systems(), base.bodies(), base.appearances(),
                    base.types(), base.regions(), base.distributions(), base.curated(), base.tuning(),
                    base.limits(), List.of(
                            new VesselDeclaration(new CelestialKey("voidcraft", "x".repeat(65)),
                                    SkyAppearance.VESSEL_HULL),
                            new VesselDeclaration(new CelestialKey("voidcraft", "bad\nkey"),
                                    SkyAppearance.VESSEL_HULL),
                            vessel("fine")));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertEquals(2, admission.refusals().stream()
                    .filter(refusal -> refusal.code() == SpaceFaultCode.KEY_NOT_REPLICABLE).count());
            assertEquals(List.of(key("fine")),
                    admission.catalog().vessels().stream().map(VesselDeclaration::key).toList());
        }

        @Test
        @DisplayName("past max_vessels the next is refused REGISTRY_FULL and the earlier ones stay")
        void cap() {
            ContentContents base = contents(List.of(), List.of(), List.of(), List.of());
            ContentContents contents = new ContentContents(base.systems(), base.bodies(), base.appearances(),
                    base.types(), base.regions(), base.distributions(), base.curated(), base.tuning(), vesselCap(2),
                    List.of(vessel("a"), vessel("b"), vessel("c")));
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertEquals(List.of(key("a"), key("b")),
                    admission.catalog().vessels().stream().map(VesselDeclaration::key).toList());
            assertTrue(refused(admission, "vessel", "c", SpaceFaultCode.REGISTRY_FULL));
        }

        @Test
        @DisplayName("a catalog with no vessel fingerprints as it did before slice 3, and one vessel changes it")
        void fingerprint() {
            long without = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog().fingerprint();
            assertEquals(7138411339697711456L, without);
            long one = ContentCatalog.admit(withVessels(valid(), List.of(vessel("harness"))), LAYOUT, SlabBand.G1)
                    .catalog()
                    .fingerprint();
            long other = ContentCatalog.admit(withVessels(valid(), List.of(vessel("skiff"))), LAYOUT, SlabBand.G1)
                    .catalog()
                    .fingerprint();
            assertNotEquals(without, one);
            assertNotEquals(one, other);
            long looks = ContentCatalog.admit(withVessels(valid(), List.of(
                    new VesselDeclaration(key("harness"), SkyAppearance.STATION_STEEL))), LAYOUT, SlabBand.G1).catalog()
                    .fingerprint();
            assertNotEquals(one, looks);
        }
    }

    @Nested
    @DisplayName("fingerprint")
    class Fingerprint {

        @Test
        @DisplayName("equal content gives an equal fingerprint, whatever the input order")
        void orderIndependent() {
            ContentContents a = contents(List.of(rock("x"), rock("y")),
                    List.of(region("r1", 3_600_000, 0, 1_000), region("r2", -3_600_000, 0, 2_000)),
                    List.of(), List.of());
            List<ContentType> types = new ArrayList<>(a.types());
            List<DiscRegion> regions = new ArrayList<>(a.regions());
            Collections.reverse(types);
            Collections.reverse(regions);
            ContentContents b = contents(types, regions, List.of(), List.of());
            assertEquals(ContentCatalog.admit(a, LAYOUT, SlabBand.G1).catalog().fingerprint(),
                    ContentCatalog.admit(b, LAYOUT, SlabBand.G1).catalog().fingerprint());
        }

        @Test
        @DisplayName("changing any admitted field changes the fingerprint")
        void sensitive() {
            long base = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog().fingerprint();
            ContentContents biggerRegion = contents(List.of(rock("rock")),
                    List.of(region("belt", 3_600_000, 0, 25_001)),
                    List.of(distribution("belt_rocks", "belt", "rock", 350, 4)),
                    List.of(curated("first_rock", "rock", 150_300, 128, -200, 24)));
            ContentContents movedRock = contents(List.of(rock("rock")),
                    List.of(region("belt", 3_600_000, 0, 25_000)),
                    List.of(distribution("belt_rocks", "belt", "rock", 350, 4)),
                    List.of(curated("first_rock", "rock", 150_301, 128, -200, 24)));
            assertNotEquals(base, ContentCatalog.admit(biggerRegion, LAYOUT, SlabBand.G1).catalog().fingerprint());
            assertNotEquals(base, ContentCatalog.admit(movedRock, LAYOUT, SlabBand.G1).catalog().fingerprint());
        }

        @Test
        @DisplayName("a type's activation range is part of the fingerprint when it has one, and a type without one "
                + "fingerprints exactly as it did before the field existed")
        void activationRangeCounts() {
            ContentType plain = rock("rock");
            ContentType wide = new ContentType(key("rock"), ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK,
                    4_000, java.util.OptionalLong.of(300));
            ContentType wider = new ContentType(key("rock"), ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK,
                    4_000, java.util.OptionalLong.of(301));
            long none = ContentCatalog.admit(contents(List.of(plain), List.of(), List.of(), List.of()), LAYOUT,
                    SlabBand.G1).catalog().fingerprint();
            long first = ContentCatalog.admit(contents(List.of(wide), List.of(), List.of(), List.of()), LAYOUT,
                    SlabBand.G1).catalog().fingerprint();
            long second = ContentCatalog.admit(contents(List.of(wider), List.of(), List.of(), List.of()), LAYOUT,
                    SlabBand.G1).catalog().fingerprint();
            assertNotEquals(none, first);
            assertNotEquals(first, second);
        }

        @Test
        @DisplayName("the fingerprint is stable across runs: this literal changes only when admitted content does")
        void stableAcrossRuns() {
            long fingerprint = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog().fingerprint();
            assertEquals(ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog().fingerprint(), fingerprint);
            assertEquals(EXPECTED_VALID_FINGERPRINT, fingerprint);
        }

        private static final long EXPECTED_VALID_FINGERPRINT = 7138411339697711456L;
    }

    @Nested
    @DisplayName("index")
    class Index {

        @Test
        @DisplayName("a region is found from the sector of its centre and from no other")
        void regionsBySector() {
            ContentCatalog catalog = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog();
            SectorIndex home = LAYOUT.sectorOf(new WorldPoint(3_600_000, 128, 0)).orElseThrow();
            SectorIndex neighbour = new SectorIndex(home.x() + 1, home.y(), home.z());
            assertEquals(List.of(key("belt")),
                    catalog.regionsAnchoredIn(home).stream().map(DiscRegion::key).toList());
            assertEquals(List.of(), catalog.regionsAnchoredIn(neighbour));
        }
    }

    @Nested
    @DisplayName("bands")
    class Bands {

        private ContentContents legalOnlyInG2() {
            return contents(List.of(rock("rock")), List.of(), List.of(),
                    List.of(curated("high_rock", "rock", 0, 500, 0, 24), curated("ok", "rock", 0, 128, 0, 24)));
        }

        @Test
        @DisplayName("a curated rock at y 500 is admitted in a G2 world and refused in a G1 world, naming G1's band")
        void curatedLegalInG2RefusedInG1() {
            ContentCatalog.Admission g2 = ContentCatalog.admit(legalOnlyInG2(), LAYOUT, SlabBand.G2);
            assertEquals(List.of(), g2.refusals());
            assertEquals(2, g2.catalog().curated().size());

            ContentCatalog.Admission g1 = ContentCatalog.admit(legalOnlyInG2(), LAYOUT, SlabBand.G1);
            assertTrue(refused(g1, "curated", "high_rock", SpaceFaultCode.NOT_IN_SLAB));
            String detail = g1.refusals().get(0).detail();
            assertTrue(detail.contains("generation 1") && detail.contains("-64") && detail.contains("319")
                    && detail.contains("500"), detail);
            assertEquals(List.of(key("ok")), g1.catalog().curated().stream().map(CuratedObject::key).toList());
        }

        @Test
        @DisplayName("a type over the band's radius ceiling is refused with it named, and legal in the taller band")
        void typeCeilingIsPerBand() {
            ContentType big = new ContentType(key("big"), ContentClass.ASTEROID, 6, 200, SkyAppearance.ROCK_DARK,
                    4_000, OptionalLong.empty());
            ContentContents contents = contents(List.of(big), List.of(), List.of(), List.of());
            ContentCatalog.Admission g1 = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(g1, "type", "big", SpaceFaultCode.NOT_IN_SLAB));
            assertTrue(g1.refusals().get(0).detail().contains("128"), g1.refusals().get(0).detail());
            assertTrue(g1.catalog().type(key("big")).isEmpty());
            assertEquals(List.of(), ContentCatalog.admit(contents, LAYOUT, SlabBand.G2).refusals());
        }

        @Test
        @DisplayName("a curated object over the band's radius ceiling is refused in a generation 1 world, whatever its "
                + "type's own range, so generation 1 admits what slice 1 admitted; the taller band admits it")
        void curatedRadiusCeilingIsPerBand() {
            ContentContents contents = contents(List.of(rock("rock")), List.of(), List.of(), List.of(
                    curated("big_rock", "rock", 0, 128, 0, 200), curated("edge_rock", "rock", 1_000, 128, 0, 128)));
            ContentCatalog.Admission g1 = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(g1, "curated", "big_rock", SpaceFaultCode.NOT_IN_SLAB));
            String detail = g1.refusals().get(0).detail();
            assertTrue(detail.contains("200") && detail.contains("128") && detail.contains("generation 1"), detail);
            assertEquals(List.of(key("edge_rock")),
                    g1.catalog().curated().stream().map(CuratedObject::key).toList(),
                    "128 is the ceiling itself and is admitted");
            ContentCatalog.Admission g2 = ContentCatalog.admit(contents, LAYOUT, SlabBand.G2);
            assertEquals(List.of(), g2.refusals());
            assertEquals(2, g2.catalog().curated().size());
        }

        @Test
        @DisplayName("a curated object's y has exact edges in both bands: band minimum + radius + 4 up to band top - "
                + "radius - 4, and one metre either side is refused")
        void curatedEdgesAreExactInEveryBand() {
            // written out here, not read from SlabBand, so a change to SlabBand's own arithmetic is caught
            int[][] bands = {{1, -64, 320}, {2, -384, 640}};
            for (int[] spec : bands) {
                SlabBand band = SlabBand.forGeneration(spec[0]).orElseThrow();
                ContentType wide = new ContentType(key("wide"), ContentClass.ASTEROID, 1,
                        band.maxObjectRadiusMetres(), SkyAppearance.ROCK_DARK, 4_000, OptionalLong.empty());
                for (long radius : new long[] {1, 16, 128, 320}) {
                    if (radius > band.maxObjectRadiusMetres()) {
                        continue;
                    }
                    long lowest = spec[1] + radius + 4;
                    long highest = spec[2] - radius - 4;
                    ContentContents contents = contents(List.of(wide), List.of(), List.of(), List.of(
                            curated("lo_in", "wide", 0, lowest, 0, radius),
                            curated("lo_out", "wide", 1_000, lowest - 1, 0, radius),
                            curated("hi_in", "wide", 2_000, highest, 0, radius),
                            curated("hi_out", "wide", 3_000, highest + 1, 0, radius)));
                    ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, band);
                    String where = "generation " + spec[0] + " radius " + radius;
                    assertEquals(List.of(key("lo_in"), key("hi_in")),
                            admission.catalog().curated().stream().map(CuratedObject::key).toList(), where);
                    assertTrue(refused(admission, "curated", "lo_out", SpaceFaultCode.NOT_IN_SLAB), where);
                    assertTrue(refused(admission, "curated", "hi_out", SpaceFaultCode.NOT_IN_SLAB), where);
                }
            }
        }

        @Test
        @DisplayName("the catalog reports the band it was admitted under, and an empty one the narrowest")
        void reportsItsBand() {
            assertEquals(SlabBand.G2, ContentCatalog.admit(valid(), LAYOUT, SlabBand.G2).catalog().band());
            assertEquals(SlabBand.G1, ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog().band());
            assertEquals(SlabBand.narrowest(), ContentCatalog.empty().band());
        }

        @Test
        @DisplayName("the band changes neither the fingerprint nor which sector a region is anchored in")
        void bandIsNotContent() {
            ContentCatalog g1 = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog();
            ContentCatalog g2 = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G2).catalog();
            assertEquals(g1.fingerprint(), g2.fingerprint());
            SectorIndex home = LAYOUT.sectorOf(new WorldPoint(3_600_000, 128, 0)).orElseThrow();
            assertEquals(g1.regionsAnchoredIn(home), g2.regionsAnchoredIn(home));
        }
    }
}
