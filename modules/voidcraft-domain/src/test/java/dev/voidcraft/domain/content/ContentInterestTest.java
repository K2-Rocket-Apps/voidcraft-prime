package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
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
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D5: what an observer is told about content: one aggregate entry per region from outside it,
 * individual objects within their type's range, never a coordinate, always bounded.
 */
class ContentInterestTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final LodPolicy LOD = LodPolicy.standard();
    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey BELT = new CelestialKey("voidcraft", "belt");
    private static final CelestialKey DIST = new CelestialKey("voidcraft", "belt_rocks");
    private static final long BELT_X = 3_600_000;
    private static final long BELT_RADIUS = 25_000;

    private static ContentType rock(long range) {
        return new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, range,
                OptionalLong.empty());
    }

    private static ContentContents contents(List<DiscRegion> regions, List<Distribution> distributions,
            List<CuratedObject> curated, ContentTuning tuning, ContentLimits limits, long range) {
        return new ContentContents(List.of(), List.of(), Map.of(), List.of(rock(range)), regions, distributions,
                curated, tuning, limits);
    }

    private static ContentCatalog catalog(ContentContents contents) {
        return catalog(contents, SlabBand.G1);
    }

    private static ContentCatalog catalog(ContentContents contents, SlabBand band) {
        ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, band);
        assertEquals(List.of(), admission.refusals());
        return admission.catalog();
    }

    private static ContentCatalog beltCatalog(int density, long range, ContentLimits limits) {
        return beltCatalog(density, range, limits, SlabBand.G1);
    }

    private static ContentCatalog beltCatalog(int density, long range, ContentLimits limits, SlabBand band) {
        return catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, BELT_RADIUS)),
                List.of(new Distribution(DIST, BELT, ROCK, density, 4, 11L)), List.of(), ContentTuning.none(),
                limits, range), band);
    }

    private static ContentInterest interestOver(ContentCatalog catalog) {
        ObjectPlanner planner = ObjectPlanner.create(42L, catalog.band().generation(), catalog).orElseThrow();
        ContentInterest interest = new ContentInterest(LAYOUT, LOD);
        interest.install(catalog, Optional.of(new PlannedCells(planner, 8_192)));
        return interest;
    }

    private static List<CelestialProjection> kind(List<CelestialProjection> entries, CelestialKind kind) {
        return entries.stream().filter(entry -> entry.kind() == kind).toList();
    }

    @Nested
    @DisplayName("aggregate region entries")
    class Aggregate {

        @Test
        @DisplayName("an observer 100 km away sees one FIELD entry pointing at the centre with atan(R/d)")
        void fromOutside() {
            ContentInterest interest = interestOver(beltCatalog(350, 4_000, ContentLimits.standard()));
            List<CelestialProjection> fields = kind(
                    interest.project(new WorldPoint(BELT_X - 100_000, SlabBand.G1.centreY(), 0), 2).entries(),
                    CelestialKind.FIELD);
            assertEquals(1, fields.size());
            CelestialProjection field = fields.get(0);
            assertEquals(BELT, field.key());
            assertEquals(Math.atan2(BELT_RADIUS, 100_000.0), field.angularRadiusRadians(), 1.0e-12);
            assertEquals(1.0, field.direction().x(), 1.0e-12);
            assertEquals(0.0, field.direction().y(), 1.0e-12);
            assertEquals(0.0, field.direction().z(), 1.0e-12);
            assertEquals(SkyAppearance.DUST_GREY, field.appearance());
            assertEquals(LOD.lodFor(field.angularRadiusRadians()).orElseThrow(), field.lod());
        }

        @Test
        @DisplayName("an observer inside the disc and within half the slab's height sees none")
        void insideTheDisc() {
            ContentInterest interest = interestOver(beltCatalog(350, 4_000, ContentLimits.standard()));
            assertEquals(List.of(), kind(interest.project(
                    new WorldPoint(BELT_X + 100, SlabBand.G1.centreY(), 50), 2).entries(), CelestialKind.FIELD));
        }

        @Test
        @DisplayName("the inside test is exact at half the slab's height: 192 m is inside and 193 m is not")
        void verticalBoundary() {
            ContentInterest interest = interestOver(beltCatalog(350, 4_000, ContentLimits.standard()));
            double half = SlabBand.G1.height() / 2.0;
            assertEquals(0, kind(interest.project(
                    new WorldPoint(BELT_X, SlabBand.G1.centreY() + half, 0), 2).entries(), CelestialKind.FIELD).size());
            assertEquals(1, kind(interest.project(
                    new WorldPoint(BELT_X, SlabBand.G1.centreY() + half + 1, 0), 2).entries(),
                    CelestialKind.FIELD).size());
        }

        @Test
        @DisplayName("an observer 1 km above the disc sees it, pointing straight down")
        void fromAbove() {
            ContentInterest interest = interestOver(beltCatalog(350, 4_000, ContentLimits.standard()));
            List<CelestialProjection> fields = kind(interest.project(
                    new WorldPoint(BELT_X, SlabBand.G1.centreY() + 1_000, 0), 2).entries(), CelestialKind.FIELD);
            assertEquals(1, fields.size());
            assertEquals(-1.0, fields.get(0).direction().y(), 1.0e-12);
            assertEquals(Math.atan2(BELT_RADIUS, 1_000.0), fields.get(0).angularRadiusRadians(), 1.0e-12);
        }

        @Test
        @DisplayName("a region none of whose types is enabled draws no dust")
        void noEnabledDistribution() {
            ContentCatalog disabled = catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, BELT_RADIUS)),
                    List.of(new Distribution(DIST, BELT, ROCK, 350, 4, 11L)), List.of(),
                    new ContentTuning(1_000, Set.of(ROCK)), ContentLimits.standard(), 4_000));
            ContentCatalog zero = catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, BELT_RADIUS)),
                    List.of(new Distribution(DIST, BELT, ROCK, 350, 4, 11L)), List.of(),
                    new ContentTuning(0, Set.of()), ContentLimits.standard(), 4_000));
            ContentCatalog bare = catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, BELT_RADIUS)), List.of(),
                    List.of(), ContentTuning.none(), ContentLimits.standard(), 4_000));
            WorldPoint observer = new WorldPoint(BELT_X - 100_000, SlabBand.G1.centreY(), 0);
            assertEquals(List.of(), interestOver(disabled).project(observer, 2).entries());
            assertEquals(List.of(), interestOver(zero).project(observer, 2).entries());
            assertEquals(List.of(), interestOver(bare).project(observer, 2).entries());
        }

        @Test
        @DisplayName("a region too far to subtend 2e-5 rad is not told about")
        void belowTheVisibilityFloor() {
            ContentCatalog tiny = catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, 10)),
                    List.of(new Distribution(DIST, BELT, ROCK, 4_000, 8, 11L)), List.of(), ContentTuning.none(),
                    ContentLimits.standard(), 4_000));
            // 10 m at 1,000 km is 1e-5 rad, under LodPolicy.standard()'s 2e-5 floor.
            assertEquals(List.of(), interestOver(tiny).project(
                    new WorldPoint(BELT_X - 1_000_000, SlabBand.G1.centreY(), 0), 2).entries());
        }

        @Test
        @DisplayName("DustGeometry: directions built from (u, a) land on the slab plane at r times the radius")
        void dustGeometry() {
            ContentInterest interest = interestOver(beltCatalog(350, 4_000, ContentLimits.standard()));
            WorldPoint observer = new WorldPoint(BELT_X - 60_000, SlabBand.G1.centreY() + 7_000, 9_000);
            CelestialProjection field = kind(interest.project(observer, 2).entries(), CelestialKind.FIELD).get(0);
            double t = Math.tan(field.angularRadiusRadians());
            for (double r : new double[] {0.0, 0.25, 0.5, 1.0}) {
                for (double theta : new double[] {0.0, 1.0, 2.5, 4.0, 5.9}) {
                    WorldVector u = field.direction();
                    double dx = u.x() + t * r * Math.cos(theta);
                    double dy = u.y();
                    double dz = u.z() + t * r * Math.sin(theta);
                    double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    dx /= length;
                    dy /= length;
                    dz /= length;
                    double lambda = (SlabBand.G1.centreY() - observer.y()) / dy;
                    double hitX = observer.x() + lambda * dx;
                    double hitZ = observer.z() + lambda * dz;
                    assertEquals(BELT_X + BELT_RADIUS * r * Math.cos(theta), hitX, 1.0e-4,
                            "x at r=" + r + " theta=" + theta);
                    assertEquals(BELT_RADIUS * r * Math.sin(theta), hitZ, 1.0e-4, "z at r=" + r + " theta=" + theta);
                }
            }
        }
    }

    @Nested
    @DisplayName("individual objects")
    class Individuals {

        @Test
        @DisplayName("inside a region the entries are exactly the in-range objects, found by brute force")
        void matchesBruteForce() {
            ContentCatalog catalog = beltCatalog(2_000, 4_000, ContentLimits.standard());
            ObjectPlanner planner = ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow();
            ContentInterest interest = new ContentInterest(LAYOUT, LOD);
            interest.install(catalog, Optional.of(new PlannedCells(planner, 8_192)));
            WorldPoint observer = new WorldPoint(BELT_X + 1_234, 140, -2_345);

            Set<CelestialKey> expected = new HashSet<>();
            Distribution distribution = catalog.distributions().get(0);
            int cx0 = ObjectPlanner.cellIndex(observer.x());
            int cz0 = ObjectPlanner.cellIndex(observer.z());
            for (int cx = cx0 - 12; cx <= cx0 + 12; cx++) {
                for (int cz = cz0 - 12; cz <= cz0 + 12; cz++) {
                    for (SpaceObject object : planner.planCell(distribution, cx, cz)) {
                        double distance = object.position().distanceTo(observer);
                        if (distance > 0 && distance <= 4_000
                                && LOD.lodFor(Math.atan2(object.radiusMetres(), distance)).isPresent()) {
                            expected.add(object.key());
                        }
                    }
                }
            }
            List<CelestialProjection> asteroids =
                    kind(interest.project(observer, 2).entries(), CelestialKind.ASTEROID);
            Set<CelestialKey> actual = asteroids.stream().map(CelestialProjection::key).collect(Collectors.toSet());
            assertTrue(expected.size() > 50, "the reference found only " + expected.size());
            assertEquals(expected, actual);
            assertEquals(asteroids.size(), actual.size(), "an object was told about twice");
        }

        @Test
        @DisplayName("each entry carries the type's appearance, a unit direction and a positive finite angle")
        void entryShape() {
            ContentInterest interest = interestOver(beltCatalog(2_000, 4_000, ContentLimits.standard()));
            for (CelestialProjection entry : kind(interest.project(
                    new WorldPoint(BELT_X, 150, 0), 2).entries(), CelestialKind.ASTEROID)) {
                assertEquals(SkyAppearance.ROCK_DARK, entry.appearance());
                assertEquals(1.0, entry.direction().length(), CelestialProjection.UNIT_TOLERANCE);
                assertTrue(entry.angularRadiusRadians() > 0 && Double.isFinite(entry.angularRadiusRadians()));
            }
        }

        @Test
        @DisplayName("a curated object is told about within its range and not beyond it")
        void curatedRange() {
            CuratedObject near =
                    new CuratedObject(new CelestialKey("voidcraft", "near_rock"), ROCK, 150_000, 128, 0, 24);
            CuratedObject far =
                    new CuratedObject(new CelestialKey("voidcraft", "far_rock"), ROCK, 160_000, 128, 0, 24);
            ContentCatalog catalog = catalog(contents(List.of(), List.of(), List.of(near, far),
                    ContentTuning.none(), ContentLimits.standard(), 4_000));
            ContentInterest interest = interestOver(catalog);
            // near is exactly 4,000 m away (in range, which is inclusive) and far is 14,000 m.
            List<CelestialProjection> told = interest.project(new WorldPoint(146_000.5, 128.5, 0.5), 2).entries();
            assertEquals(List.of(near.key()), told.stream().map(CelestialProjection::key).toList());
            List<CelestialProjection> farther = interest.project(new WorldPoint(145_999.5, 128.5, 0.5), 2).entries();
            assertEquals(List.of(), farther);
        }

        @Test
        @DisplayName("a curated object still appears when there is no planner, because it needs no generation")
        void curatedWithoutAPlanner() {
            CuratedObject first =
                    new CuratedObject(new CelestialKey("voidcraft", "first_rock"), ROCK, 150_300, 128, -200, 24);
            ContentCatalog catalog = catalog(contents(List.of(), List.of(), List.of(first), ContentTuning.none(),
                    ContentLimits.standard(), 4_000));
            ContentInterest interest = new ContentInterest(LAYOUT, LOD);
            interest.install(catalog, Optional.empty());
            assertEquals(1, interest.project(new WorldPoint(150_000, 128, 0), 2).entries().size());
        }

        @Test
        @DisplayName("a disabled type's curated object is not told about")
        void disabledCurated() {
            CuratedObject first =
                    new CuratedObject(new CelestialKey("voidcraft", "first_rock"), ROCK, 150_300, 128, -200, 24);
            ContentCatalog catalog = catalog(contents(List.of(), List.of(), List.of(first),
                    new ContentTuning(1_000, Set.of(ROCK)), ContentLimits.standard(), 4_000));
            assertEquals(List.of(), interestOver(catalog).project(new WorldPoint(150_000, 128, 0), 2).entries());
        }
    }

    @Nested
    @DisplayName("bounds")
    class Bounds {

        @Test
        @DisplayName("a query visits at most cellsPerQuery cells, counts the cap, and still answers")
        void cellCap() {
            ContentLimits limits = TestLimits.of(256, 1_024, 2_048, 4_096, 100_000L, 64, 8_192, 50);
            ContentInterest interest = interestOver(beltCatalog(4_000, 4_000, limits));
            ContentInterest.Result result = interest.project(new WorldPoint(BELT_X, 150, 0), 2);
            assertTrue(interest.lastCellsVisited() <= 50, "visited " + interest.lastCellsVisited());
            assertTrue(interest.cellCapHits() >= 1);
            assertFalse(result.entries().isEmpty());
            for (CelestialProjection entry : result.entries()) {
                assertTrue(entry.angularRadiusRadians() > 0);
            }
        }

        @Test
        @DisplayName("the cell budget is shared fairly: every distribution's nearby rocks are told, and a cap is "
                + "counted once per query")
        void budgetIsSharedAcrossDistributions() {
            // A review found one distribution's ring walk could spend the whole budget, so the
            // distributions after it told the observer nothing, including rocks a few hundred metres away.
            List<Distribution> distributions = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                distributions.add(new Distribution(new CelestialKey("voidcraft", "rocks_" + i), BELT, ROCK, 350, 1,
                        100L + i));
            }
            ContentCatalog catalog = catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, BELT_RADIUS)),
                    distributions, List.of(), ContentTuning.none(), ContentLimits.standard(), 4_000));
            ObjectPlanner planner = ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow();
            ContentInterest interest = interestOver(catalog);
            WorldPoint observer = new WorldPoint(BELT_X, 150, 0);

            Set<CelestialKey> told = interest.project(observer, 2).entries().stream()
                    .map(CelestialProjection::key).collect(Collectors.toSet());

            Set<CelestialKey> nearby = new HashSet<>();
            for (Distribution distribution : distributions) {
                int cxLast = ObjectPlanner.cellIndex(BELT_X + 1_000.0);
                for (int cx = ObjectPlanner.cellIndex(BELT_X - 1_000.0); cx <= cxLast; cx++) {
                    for (int cz = ObjectPlanner.cellIndex(-1_000.0); cz <= ObjectPlanner.cellIndex(1_000.0); cz++) {
                        for (SpaceObject object : planner.planCell(distribution, cx, cz)) {
                            double distance = object.position().distanceTo(observer);
                            if (distance > 0.0 && distance <= 1_000.0) {
                                nearby.add(object.key());
                            }
                        }
                    }
                }
            }
            assertTrue(nearby.size() >= 40, "the fixture should put rocks near the observer, found " + nearby.size());
            Set<CelestialKey> missing = new HashSet<>(nearby);
            missing.removeAll(told);
            assertEquals(Set.of(), missing, "rocks within 1 km that were not told");
            assertEquals(1L, interest.cellCapHits(), "one capped query is one cap hit, however many distributions");
        }

        @Test
        @DisplayName("a failed install changes nothing: the interest keeps serving the content it had")
        void installIsAtomic() {
            // A review found install assigned the catalog before checking the cells, so an install that
            // threw left the new catalog serving with the old cache.
            ContentCatalog before = beltCatalog(350, 4_000, ContentLimits.standard());
            ContentInterest interest = interestOver(before);
            WorldPoint observer = new WorldPoint(BELT_X, 150, 0);
            List<CelestialProjection> served = interest.project(observer, 2).entries();
            long revision = interest.revision();

            ContentCatalog other = catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, 1_000)),
                    List.of(new Distribution(DIST, BELT, ROCK, 350, 4, 11L)), List.of(), ContentTuning.none(),
                    ContentLimits.standard(), 4_000));
            assertThrows(NullPointerException.class, () -> interest.install(other, null));

            assertEquals(revision, interest.revision());
            assertEquals(served, interest.project(observer, 2).entries());
        }

        @Test
        @DisplayName("scanning for diagnostics is ring-ordered, fair across distributions, says when it ran out "
                + "of cells, and leaves every counter alone")
        void scanIsQuiet() {
            List<Distribution> distributions = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                distributions.add(new Distribution(new CelestialKey("voidcraft", "rocks_" + i), BELT, ROCK, 350, 1,
                        100L + i));
            }
            ContentCatalog catalog = catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, BELT_RADIUS)),
                    distributions, List.of(), ContentTuning.none(), ContentLimits.standard(), 4_000));
            ObjectPlanner planner = ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow();
            PlannedCells cache = new PlannedCells(planner, 8_192);
            ContentInterest interest = new ContentInterest(LAYOUT, LOD);
            interest.install(catalog, Optional.of(cache));
            WorldPoint observer = new WorldPoint(BELT_X, 150, 0);
            interest.project(observer, 2);
            int visited = interest.lastCellsVisited();
            long capHits = interest.cellCapHits();
            long hits = cache.hits();
            long misses = cache.misses();

            ContentInterest.Scan scan = interest.proceduralObjectsWithin(observer, 2, 4_000);

            assertTrue(scan.budgetReached(), "20 windows of about 289 cells pass the 4,096 budget");
            Set<String> distributionsSeen = scan.objects().stream()
                    .filter(object -> object.position().distanceTo(observer) <= 1_000.0)
                    .map(object -> object.key().path().substring(0, object.key().path().indexOf('/')))
                    .collect(Collectors.toSet());
            assertEquals(20, distributionsSeen.size(), "every distribution's nearby rocks, not only the first ones'");
            assertEquals(visited, interest.lastCellsVisited());
            assertEquals(capHits, interest.cellCapHits());
            assertEquals(hits, cache.hits());
            assertEquals(misses, cache.misses());

            // A look from somewhere no real query has been visits cells that are not cached, and must not
            // leave them behind: a diagnostic may not change how many cells the cache reports holding.
            int held = cache.size();
            ContentInterest.Scan elsewhere = interest.proceduralObjectsWithin(
                    new WorldPoint(BELT_X + 12_000, 150, 0), 2, 4_000);
            assertFalse(elsewhere.objects().isEmpty(), "the fixture should find rocks there, or this proves nothing");
            assertEquals(held, cache.size(), "a diagnostic must not fill the cache a player's sky reads");
        }

        @Test
        @DisplayName("a cache asked inside quietly() neither counts nor remembers, and is ordinary again afterwards")
        void quietlyIsScoped() {
            ContentCatalog catalog = beltCatalog(350, 4_000, ContentLimits.standard());
            ObjectPlanner planner = ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow();
            PlannedCells cache = new PlannedCells(planner, 8_192);
            Distribution distribution = catalog.distributions().get(0);

            cache.quietly(() -> cache.cell(distribution, 7_031, 0));
            assertEquals(0, cache.size());
            assertEquals(0L, cache.hits());
            assertEquals(0L, cache.misses());

            cache.cell(distribution, 7_031, 0);
            assertEquals(1, cache.size());
            assertEquals(1L, cache.misses());

            assertThrows(IllegalStateException.class, () -> cache.quietly(() -> {
                throw new IllegalStateException("a failing diagnostic");
            }));
            cache.cell(distribution, 7_032, 0);
            assertEquals(2, cache.size(), "the scope ended with the exception, so this ask is remembered again");
        }

        @Test
        @DisplayName("an uncapped query reports how many cells it visited and no cap hit")
        void noCapHit() {
            ContentInterest interest = interestOver(beltCatalog(350, 4_000, ContentLimits.standard()));
            interest.project(new WorldPoint(BELT_X, 150, 0), 2);
            assertTrue(interest.lastCellsVisited() > 0);
            assertTrue(interest.lastCellsVisited() <= 4_096);
            assertEquals(0L, interest.cellCapHits());
        }

        @Test
        @DisplayName("a region outside the sector neighbourhood costs nothing: no cells, no entry")
        void sectorNeighbourhood() {
            CelestialKey far = new CelestialKey("voidcraft", "far_belt");
            ContentCatalog catalog = catalog(contents(List.of(new DiscRegion(far, 2_000_000, 0, 20_000)),
                    List.of(new Distribution(new CelestialKey("voidcraft", "far_rocks"), far, ROCK, 350, 4, 3L)),
                    List.of(), ContentTuning.none(), ContentLimits.standard(), 4_000));
            ContentInterest interest = interestOver(catalog);
            WorldPoint origin = new WorldPoint(0, SlabBand.G1.centreY(), 0);
            assertEquals(List.of(), interest.project(origin, 1).entries());
            assertEquals(0, interest.lastCellsVisited());
            assertEquals(1, kind(interest.project(origin, 2).entries(), CelestialKind.FIELD).size());
        }
    }

    @Nested
    @DisplayName("what is near a point: activation's question")
    class Near {

        private ContentInterest interest;
        private PlannedCells cells;

        private ContentCatalog install(ContentCatalog catalog) {
            ObjectPlanner planner = ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow();
            cells = new PlannedCells(planner, 8_192);
            interest = new ContentInterest(LAYOUT, LOD);
            interest.install(catalog, Optional.of(cells));
            return catalog;
        }

        @Test
        @DisplayName("every object whose edge is within the radius is found and no other: the same set as a brute "
                + "force walk of the cells")
        void matchesBruteForce() {
            ContentCatalog catalog = install(beltCatalog(1_000, 4_000, ContentLimits.standard()));
            WorldPoint at = new WorldPoint(BELT_X + 50.5, SlabBand.G1.centreY(), -30.5);
            long radius = 700;
            Set<String> found = interest.near(at, radius).stream().map(o -> o.key().toString())
                    .collect(Collectors.toSet());
            ObjectPlanner planner = ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow();
            Set<String> expected = new HashSet<>();
            Distribution distribution = catalog.distributions().get(0);
            for (int cx = ObjectPlanner.cellIndex(at.x() - 900); cx <= ObjectPlanner.cellIndex(at.x() + 900); cx++) {
                for (int cz = ObjectPlanner.cellIndex(at.z() - 900); cz <= ObjectPlanner.cellIndex(at.z() + 900);
                        cz++) {
                    for (SpaceObject object : planner.planCell(distribution, cx, cz)) {
                        if (object.position().distanceTo(at) <= radius + object.radiusMetres()) {
                            expected.add(object.key().toString());
                        }
                    }
                }
            }
            assertTrue(expected.size() > 5, "the brute force found only " + expected.size());
            assertEquals(expected, found);
            assertEquals(found.size(), interest.near(at, radius).size(), "each at most once");
        }

        @Test
        @DisplayName("a curated object is found by its edge, not its centre: 480 m reaches a radius-24 rock at 500 m")
        void curatedByItsEdge() {
            ContentCatalog catalog = install(catalog(contents(List.of(), List.of(),
                    List.of(new CuratedObject(new CelestialKey("voidcraft", "landmark"), ROCK, 500, 128, 0, 24)),
                    ContentTuning.none(), ContentLimits.standard(), 4_000)));
            WorldPoint origin = new WorldPoint(0.5, 128.5, 0.5);
            assertEquals(List.of(), interest.near(origin, 400));
            assertEquals(1, interest.near(origin, 480).size());
            assertEquals(new CelestialKey("voidcraft", "landmark"), interest.near(origin, 480).get(0).key());
            assertEquals(1, catalog.curated().size());
        }

        @Test
        @DisplayName("a disabled type is never found")
        void disabledTypes() {
            ContentCatalog catalog = install(catalog(contents(List.of(new DiscRegion(BELT, BELT_X, 0, BELT_RADIUS)),
                    List.of(new Distribution(DIST, BELT, ROCK, 1_000, 4, 11L)),
                    List.of(new CuratedObject(new CelestialKey("voidcraft", "landmark"), ROCK, BELT_X, 128, 0, 24)),
                    new ContentTuning(1_000, Set.of(ROCK)), ContentLimits.standard(), 4_000)));
            assertEquals(1, catalog.curated().size());
            assertEquals(List.of(), interest.near(new WorldPoint(BELT_X + 0.5, 128.5, 0.5), 700));
        }

        @Test
        @DisplayName("asking is real work: it fills the cache, but it does not touch the interest query's own "
                + "last-cells counter")
        void countedButNotTheSkyStats() {
            install(beltCatalog(1_000, 4_000, ContentLimits.standard()));
            assertEquals(0, cells.size());
            interest.near(new WorldPoint(BELT_X + 0.5, 128.5, 0.5), 700);
            assertTrue(cells.size() > 0, "the cells were cached");
            assertTrue(cells.hits() + cells.misses() > 0);
            assertEquals(0, interest.lastCellsVisited());
        }

        @Test
        @DisplayName("a query that runs out of cells says so in the cell-cap counter and still answers with what it "
                + "reached")
        void cellCap() {
            ContentLimits one = TestLimits.of(256, 1_024, 2_048, 4_096, 100_000L, 64, 8_192, 1);
            install(beltCatalog(1_000, 4_000, one));
            assertEquals(0, interest.cellCapHits());
            interest.near(new WorldPoint(BELT_X + 0.5, 128.5, 0.5), 700);
            assertEquals(1, interest.cellCapHits());
        }

        @Test
        @DisplayName("a point outside the envelope, and a world with no planner, find nothing and do not throw")
        void degenerate() {
            install(beltCatalog(1_000, 4_000, ContentLimits.standard()));
            assertEquals(List.of(), interest.near(new WorldPoint(1.0e12, 0, 0), 700));
            ContentInterest bare = new ContentInterest(LAYOUT, LOD);
            assertEquals(List.of(), bare.near(new WorldPoint(0, 0, 0), 700));
        }
    }

    @Nested
    @DisplayName("SIMULATED: told only for an object that stands, to an observer near it")
    class Simulated {

        private final CelestialKey landmark = new CelestialKey("voidcraft", "landmark");
        private final java.util.Set<CelestialKey> standing = new HashSet<>();
        private final java.util.Map<CelestialKey, SpaceObject> geometry = new java.util.HashMap<>();
        private long viewVersion;

        private final RealizationView view = new RealizationView() {
            @Override
            public SpaceObject effective(SpaceObject planned) {
                return geometry.getOrDefault(planned.key(), planned);
            }

            @Override
            public boolean simulated(CelestialKey key) {
                return standing.contains(key);
            }

            @Override
            public long version() {
                return viewVersion;
            }
        };

        private ContentInterest interest(Optional<Long> rangeOverride) {
            ContentType type = rangeOverride
                    .map(range -> new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                            java.util.OptionalLong.of(range)))
                    .orElse(rock(4_000));
            ContentContents contents = new ContentContents(List.of(), List.of(), Map.of(), List.of(type), List.of(),
                    List.of(), List.of(new CuratedObject(landmark, ROCK, 500, 128, 0, 24)), ContentTuning.none(),
                    ContentLimits.standard());
            ContentInterest interest = interestOver(catalog(contents));
            interest.attach(view);
            return interest;
        }

        private Optional<CelestialProjection> told(ContentInterest interest, double observerX) {
            return interest.project(new WorldPoint(observerX, 128.5, 0.5), 2).entries().stream()
                    .filter(entry -> entry.key().equals(landmark)).findFirst();
        }

        @Test
        @DisplayName("an object that stands is SIMULATED to an observer within its activation range of its edge, and "
                + "has its ordinary level beyond it: the glyph returns as you leave")
        void perObserver() {
            ContentInterest interest = interest(Optional.empty());
            standing.add(landmark);
            // Edge distance = centre distance - 24. The centre is at x = 500.5.
            assertEquals(SpaceLod.SIMULATED, told(interest, 500.5 - 24 - 100).orElseThrow().lod(), "100 m");
            assertEquals(SpaceLod.SIMULATED, told(interest, 500.5 - 24 - 192).orElseThrow().lod(), "192 m");
            assertEquals(SpaceLod.NEAR_FIELD, told(interest, 500.5 - 24 - 193).orElseThrow().lod(), "193 m");
            assertEquals(SpaceLod.SHELL, told(interest, 500.5 - 24 - 2_000).orElseThrow().lod(), "2 km");
        }

        @Test
        @DisplayName("an object that does not stand is never SIMULATED, however near the observer is")
        void notStanding() {
            ContentInterest interest = interest(Optional.empty());
            for (double x : new double[] {500.5 - 24 - 10, 500.5 - 24 - 100, 500.5 - 24 - 192}) {
                assertTrue(told(interest, x).orElseThrow().lod() != SpaceLod.SIMULATED, "x = " + x);
            }
        }

        @Test
        @DisplayName("a type's own activation range is the range: 50 m here")
        void typeRange() {
            ContentInterest interest = interest(Optional.of(50L));
            standing.add(landmark);
            assertEquals(SpaceLod.SIMULATED, told(interest, 500.5 - 24 - 50).orElseThrow().lod());
            assertTrue(told(interest, 500.5 - 24 - 51).orElseThrow().lod() != SpaceLod.SIMULATED);
        }

        @Test
        @DisplayName("the glyph is drawn where the blocks are: direction and size follow the recorded geometry")
        void recordedGeometry() {
            ContentInterest interest = interest(Optional.empty());
            SpaceObject planned = ObjectPlanner.curated(catalog(contentsWithLandmark())).get(0);
            geometry.put(landmark, new SpaceObject(landmark, ROCK, ContentClass.ASTEROID,
                    new WorldPoint(500.5, 128.5, 300.5), 6, planned.seed(), 0));
            CelestialProjection entry = told(interest, 0.5).orElseThrow();
            double expectedDistance = Math.sqrt(500.0 * 500.0 + 300.0 * 300.0);
            assertEquals(Math.atan2(6, expectedDistance), entry.angularRadiusRadians(), 1.0e-9);
            assertTrue(entry.direction().z() > 0.4, "it points towards z = 300, not z = 0");
        }

        @Test
        @DisplayName("the coalescing revision moves when content is installed and when the view's version moves")
        void coalescingRevision() {
            ContentInterest interest = interest(Optional.empty());
            long before = interest.coalescingRevision();
            long installs = interest.revision();
            viewVersion++;
            assertEquals(before + 1, interest.coalescingRevision());
            assertEquals(installs, interest.revision(), "the view's version is not an install");
            interest.install(catalog(contentsWithLandmark()), Optional.empty());
            assertEquals(before + 2, interest.coalescingRevision());
            assertEquals(installs + 1, interest.revision());
        }

        private ContentContents contentsWithLandmark() {
            return new ContentContents(List.of(), List.of(), Map.of(), List.of(rock(4_000)), List.of(), List.of(),
                    List.of(new CuratedObject(landmark, ROCK, 500, 128, 0, 24)), ContentTuning.none(),
                    ContentLimits.standard());
        }
    }

    @Nested
    @DisplayName("degenerate observers")
    class Degenerate {

        @Test
        @DisplayName("an observer exactly on an object, exactly on a region's rim, or outside the envelope")
        void noExceptionsAndNoNaN() {
            CuratedObject here = new CuratedObject(new CelestialKey("voidcraft", "here"), ROCK, 150_000, 128, 0, 24);
            CelestialKey ring = new CelestialKey("voidcraft", "ring");
            ContentCatalog catalog = catalog(contents(List.of(new DiscRegion(ring, BELT_X, 0, BELT_RADIUS)),
                    List.of(new Distribution(new CelestialKey("voidcraft", "ring_rocks"), ring, ROCK, 2_000, 4, 5L)),
                    List.of(here), ContentTuning.none(), ContentLimits.standard(), 4_000));
            ContentInterest interest = interestOver(catalog);
            List<WorldPoint> observers = List.of(
                    new WorldPoint(150_000.5, 128.5, 0.5),
                    new WorldPoint(BELT_X + BELT_RADIUS, SlabBand.G1.centreY(), 0),
                    new WorldPoint(BELT_X, SlabBand.G1.centreY(), 0),
                    new WorldPoint(7_500_000, 128, 0),
                    new WorldPoint(-6_500_000, 128, -6_500_000),
                    new WorldPoint(499_999.5, 128, 499_999.5));
            for (WorldPoint observer : observers) {
                List<CelestialProjection> entries = interest.project(observer, 2).entries();
                for (CelestialProjection entry : entries) {
                    assertEquals(1.0, entry.direction().length(), CelestialProjection.UNIT_TOLERANCE);
                    assertTrue(Double.isFinite(entry.direction().x()) && Double.isFinite(entry.direction().y())
                            && Double.isFinite(entry.direction().z()));
                    assertTrue(entry.angularRadiusRadians() > 0 && Double.isFinite(entry.angularRadiusRadians()));
                }
            }
            assertEquals(List.of(), interest.project(new WorldPoint(7_500_000, 128, 0), 2).entries());
            // Slice 3 changed this: an observer exactly on an object was told nothing of it, which is a gap in the
            // object's identity between the entry it had a metre away and the one it has a metre away on the other
            // side. It is told, with a direction that has no meaning and so points up.
            List<CelestialProjection> onIt = interest.project(observers.get(0), 2).entries().stream()
                    .filter(entry -> entry.key().equals(here.key())).toList();
            assertEquals(1, onIt.size(), "an observer on an object is told of it, once");
            assertEquals(new dev.voidcraft.model.space.WorldVector(0.0, 1.0, 0.0), onIt.get(0).direction());
        }
    }

    @Nested
    @DisplayName("installation")
    class Installation {

        @Test
        @DisplayName("the revision grows with every install, and an empty catalog tells nothing")
        void revision() {
            ContentInterest interest = new ContentInterest(LAYOUT, LOD);
            long before = interest.revision();
            interest.install(beltCatalog(350, 4_000, ContentLimits.standard()), Optional.empty());
            long afterOne = interest.revision();
            interest.install(ContentCatalog.empty(), Optional.empty());
            assertTrue(afterOne > before);
            assertTrue(interest.revision() > afterOne);
            assertEquals(List.of(), interest.project(new WorldPoint(BELT_X - 100_000, SlabBand.G1.centreY(), 0), 2)
                    .entries());
        }

        @Test
        @DisplayName("with no planner the aggregates remain and no individuals are told about")
        void noPlanner() {
            ContentInterest interest = new ContentInterest(LAYOUT, LOD);
            interest.install(beltCatalog(2_000, 4_000, ContentLimits.standard()), Optional.empty());
            List<CelestialProjection> inside = interest.project(new WorldPoint(BELT_X, 150, 0), 2).entries();
            assertEquals(List.of(), inside);
            assertEquals(1, kind(interest.project(
                    new WorldPoint(BELT_X - 100_000, SlabBand.G1.centreY(), 0), 2).entries(),
                    CelestialKind.FIELD).size());
        }

        @Test
        @DisplayName("the per-observer cap is the installed catalog's limit")
        void projectedCap() {
            ContentInterest interest = new ContentInterest(LAYOUT, LOD);
            assertEquals(ContentLimits.standard().projectedPerObserver(), interest.projectedPerObserver());
            ContentLimits five = TestLimits.of(256, 1_024, 2_048, 4_096, 100_000L, 5, 8_192, 4_096);
            interest.install(beltCatalog(350, 4_000, five), Optional.empty());
            assertEquals(5, interest.projectedPerObserver());
        }

        @Test
        @DisplayName("two interests over one catalog and planner tell two observers the same thing in the same order")
        void deterministicAcrossInstances() {
            ContentCatalog catalog = beltCatalog(2_000, 4_000, ContentLimits.standard());
            WorldPoint observer = new WorldPoint(BELT_X - 500, 128, 700);
            List<CelestialProjection> a = interestOver(catalog).project(observer, 2).entries();
            List<CelestialProjection> b = interestOver(catalog).project(observer, 2).entries();
            assertEquals(a, b);
            List<CelestialKey> keys = new ArrayList<>(a.stream().map(CelestialProjection::key).toList());
            assertEquals(keys.size(), new HashSet<>(keys).size());
            assertNotEquals(0, keys.size());
        }
    }

    @Nested
    @DisplayName("bands")
    class Bands {

        private ContentInterest over(SlabBand band) {
            return interestOver(beltCatalog(350, 4_000, ContentLimits.standard(), band));
        }

        @Test
        @DisplayName("near the old limits a G1 world answers as slice 1 did: 320 is inside, 321 is not")
        void g1AtTheOldLimits() {
            ContentInterest interest = over(SlabBand.G1);
            for (double y : new double[] {SlabBand.G1.centreY() + 192.0, SlabBand.G1.centreY() - 192.0}) {
                assertEquals(0, kind(interest.project(new WorldPoint(BELT_X, y, 0), 2).entries(),
                        CelestialKind.FIELD).size(), "y " + y);
            }
            for (double y : new double[] {321.0, -65.0}) {
                assertEquals(1, kind(interest.project(new WorldPoint(BELT_X, y, 0), 2).entries(),
                        CelestialKind.FIELD).size(), "y " + y);
            }
        }

        @Test
        @DisplayName("the same observers in a G2 world are inside its taller band: 321 and -65 see no dust sheet")
        void g2AtTheOldLimits() {
            ContentInterest interest = over(SlabBand.G2);
            for (double y : new double[] {319.0, 320.0, 321.0, 400.0, -64.0, -65.0, -200.0}) {
                assertEquals(0, kind(interest.project(new WorldPoint(BELT_X, y, 0), 2).entries(),
                        CelestialKind.FIELD).size(), "y " + y);
            }
            assertEquals(1, kind(interest.project(new WorldPoint(BELT_X, 128 + 513.0, 0), 2).entries(),
                    CelestialKind.FIELD).size());
        }

        @Test
        @DisplayName("a region's dust is drawn in the band's plane: y 128 in both, so G1 and G2 look alike from afar")
        void theSheetIsInTheSamePlane() {
            for (SlabBand band : new SlabBand[] {SlabBand.G1, SlabBand.G2}) {
                List<CelestialProjection> fields = kind(over(band).project(
                        new WorldPoint(BELT_X - 100_000, band.centreY(), 0), 2).entries(), CelestialKind.FIELD);
                assertEquals(1, fields.size());
                assertEquals(0.0, fields.get(0).direction().y(), 1.0e-12, band.describe());
            }
        }
    }
}
