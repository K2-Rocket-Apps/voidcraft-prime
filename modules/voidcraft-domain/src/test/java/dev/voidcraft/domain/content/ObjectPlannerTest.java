package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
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
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D2 and D4: placement is a pure function of the seed, the generation and the cell, and a
 * change to density or tuning never renames or moves an object that survives it.
 */
class ObjectPlannerTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final long SEED = 42L;
    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey BELT = new CelestialKey("voidcraft", "belt");
    private static final CelestialKey DIST = new CelestialKey("voidcraft", "belt_rocks");

    /** A catalog with one region centred on the origin, one type and one distribution. */
    private record Fixture(ContentCatalog catalog, Distribution distribution, ObjectPlanner planner) {
    }

    private static Fixture fixture(long regionRadius, int densityMilli, int slots, ContentTuning tuning,
            long seed) {
        ContentType type = new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                OptionalLong.empty());
        DiscRegion region = new DiscRegion(BELT, 0, 0, regionRadius);
        Distribution distribution = new Distribution(DIST, BELT, ROCK, densityMilli, slots, 11L);
        ContentContents contents = new ContentContents(List.of(), List.of(), Map.of(), List.of(type),
                List.of(region), List.of(distribution), List.of(), tuning, ContentLimits.standard());
        ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT);
        assertEquals(List.of(), admission.refusals());
        ObjectPlanner planner = ObjectPlanner.create(seed, ObjectGeneration.G1, admission.catalog()).orElseThrow();
        return new Fixture(admission.catalog(), distribution, planner);
    }

    private static Fixture fixture(int densityMilli) {
        return fixture(25_000, densityMilli, 4, ContentTuning.none(), SEED);
    }

    private static Map<CelestialKey, SpaceObject> byKey(List<SpaceObject> objects) {
        Map<CelestialKey, SpaceObject> map = new LinkedHashMap<>();
        for (SpaceObject object : objects) {
            map.put(object.key(), object);
        }
        return map;
    }

    @Nested
    @DisplayName("identity")
    class Identity {

        @Test
        @DisplayName("densityChangeOnlyAddsOrRemoves: raising density never renames or moves a survivor")
        void densityChangeOnlyAddsOrRemoves() {
            Fixture low = fixture(250);
            Fixture high = fixture(1_000);
            int survivors = 0;
            int added = 0;
            for (int cx = -40; cx <= 40; cx++) {
                for (int cz = -40; cz <= 40; cz++) {
                    Map<CelestialKey, SpaceObject> lowCell = byKey(low.planner().planCell(low.distribution(), cx, cz));
                    Map<CelestialKey, SpaceObject> highCell =
                            byKey(high.planner().planCell(high.distribution(), cx, cz));
                    for (Map.Entry<CelestialKey, SpaceObject> entry : lowCell.entrySet()) {
                        SpaceObject same = highCell.get(entry.getKey());
                        assertNotNull(same, "an object present at low density vanished at high density");
                        assertEquals(entry.getValue(), same);
                        survivors++;
                    }
                    added += highCell.size() - lowCell.size();
                }
            }
            assertTrue(survivors > 0, "the fixture produced no objects at low density");
            assertTrue(added > 0, "raising density added nothing");
        }

        @Test
        @DisplayName("the density multiplier obeys the same rule: it only adds or removes")
        void multiplierOnlyAddsOrRemoves() {
            Fixture base = fixture(25_000, 500, 4, ContentTuning.none(), SEED);
            Fixture doubled = fixture(25_000, 500, 4, new ContentTuning(2_000, Set.of()), SEED);
            for (int cx = -30; cx <= 30; cx++) {
                for (int cz = -30; cz <= 30; cz++) {
                    Map<CelestialKey, SpaceObject> before = byKey(base.planner().planCell(base.distribution(), cx, cz));
                    Map<CelestialKey, SpaceObject> after =
                            byKey(doubled.planner().planCell(doubled.distribution(), cx, cz));
                    for (Map.Entry<CelestialKey, SpaceObject> entry : before.entrySet()) {
                        assertEquals(entry.getValue(), after.get(entry.getKey()));
                    }
                }
            }
        }

        @Test
        @DisplayName("two planners with one seed, generation and catalog plan every cell identically")
        void deterministic() {
            Fixture a = fixture(500);
            Fixture b = fixture(500);
            for (int cx = -20; cx <= 20; cx++) {
                for (int cz = -20; cz <= 20; cz++) {
                    assertEquals(a.planner().planCell(a.distribution(), cx, cz),
                            b.planner().planCell(b.distribution(), cx, cz));
                }
            }
        }

        @Test
        @DisplayName("a different seed plans a different sky")
        void seedMatters() {
            Fixture a = fixture(25_000, 500, 4, ContentTuning.none(), 1L);
            Fixture b = fixture(25_000, 500, 4, ContentTuning.none(), 2L);
            boolean differs = false;
            for (int cx = -20; cx <= 20 && !differs; cx++) {
                for (int cz = -20; cz <= 20 && !differs; cz++) {
                    differs = !a.planner().planCell(a.distribution(), cx, cz)
                            .equals(b.planner().planCell(b.distribution(), cx, cz));
                }
            }
            assertTrue(differs);
        }

        @Test
        @DisplayName("every key is <distribution>/g1/<cx>.<cz>.<slot>, replicable, and unique")
        void keys() {
            Fixture fixture = fixture(25_000, 1_500, 2, ContentTuning.none(), SEED);
            Pattern shape = Pattern.compile("belt_rocks/g1/-?\\d+\\.-?\\d+\\.[01]");
            Set<CelestialKey> seen = new HashSet<>();
            for (int cx = -40; cx <= 40; cx++) {
                for (int cz = -40; cz <= 40; cz++) {
                    for (SpaceObject object : fixture.planner().planCell(fixture.distribution(), cx, cz)) {
                        assertTrue(shape.matcher(object.key().path()).matches(), object.key().path());
                        assertEquals("voidcraft", object.key().namespace());
                        assertTrue(object.key().isReplicable());
                        assertEquals(ObjectGeneration.G1, object.generation());
                        assertTrue(seen.add(object.key()), "duplicate key " + object.key());
                    }
                }
            }
            assertTrue(seen.size() > 100);
        }

        @Test
        @DisplayName("objects come back in ascending slot order and never more than the slots offered")
        void slotOrder() {
            Fixture fixture = fixture(25_000, 2_000, 2, ContentTuning.none(), SEED);
            for (int cx = -30; cx <= 30; cx++) {
                for (int cz = -30; cz <= 30; cz++) {
                    List<SpaceObject> cell = fixture.planner().planCell(fixture.distribution(), cx, cz);
                    assertTrue(cell.size() <= 2);
                    int previous = -1;
                    for (SpaceObject object : cell) {
                        String path = object.key().path();
                        int slot = Integer.parseInt(path.substring(path.lastIndexOf('.') + 1));
                        assertTrue(slot > previous);
                        previous = slot;
                    }
                }
            }
        }
    }

    @Nested
    @DisplayName("shape")
    class Shape {

        @Test
        @DisplayName("the count over 10,000 cells is within 5 percent of cells times density")
        void statistics() {
            // The window's corner is 36,204 m out, so a 40 km region contains all 10,000 cells.
            Fixture fixture = fixture(40_000, 500, 4, ContentTuning.none(), SEED);
            long total = 0;
            for (int cx = -50; cx < 50; cx++) {
                for (int cz = -50; cz < 50; cz++) {
                    total += fixture.planner().planCell(fixture.distribution(), cx, cz).size();
                }
            }
            double expected = 10_000 * 0.5;
            assertTrue(Math.abs(total - expected) < expected * 0.05, "expected about " + expected + " got " + total);
        }

        @Test
        @DisplayName("every object sits in its cell, inside the slab with its margin, inside the region and its radii")
        void bounds() {
            Fixture fixture = fixture(25_000, 2_000, 2, ContentTuning.none(), SEED);
            int checked = 0;
            for (int cx = -60; cx <= 60; cx++) {
                for (int cz = -60; cz <= 60; cz++) {
                    for (SpaceObject object : fixture.planner().planCell(fixture.distribution(), cx, cz)) {
                        long x = (long) Math.floor(object.position().x());
                        long y = (long) Math.floor(object.position().y());
                        long z = (long) Math.floor(object.position().z());
                        assertEquals(0.5, object.position().x() - x);
                        assertTrue(x >= cx * 512L && x < (cx + 1) * 512L, "x outside its cell");
                        assertTrue(z >= cz * 512L && z < (cz + 1) * 512L, "z outside its cell");
                        assertTrue(x * x + z * z <= 25_000L * 25_000L, "outside the region's disc");
                        assertTrue(object.radiusMetres() >= 6 && object.radiusMetres() <= 40);
                        assertTrue(y - object.radiusMetres() >= SlabBand.MIN_Y + SlabBand.EDGE_MARGIN_METRES);
                        assertTrue(y + object.radiusMetres() <= SlabBand.MAX_Y_EXCLUSIVE - SlabBand.EDGE_MARGIN_METRES);
                        checked++;
                    }
                }
            }
            assertTrue(checked > 500);
        }

        @Test
        @DisplayName("a cell wholly outside the region plans nothing")
        void outsideTheRegion() {
            Fixture fixture = fixture(25_000, 4_000, 8, ContentTuning.none(), SEED);
            assertEquals(List.of(), fixture.planner().planCell(fixture.distribution(), 100, 0));
            assertEquals(List.of(), fixture.planner().planCell(fixture.distribution(), 0, -100));
        }

        @Test
        @DisplayName("radii span the type's range rather than clustering at one end")
        void radiiSpread() {
            Fixture fixture = fixture(45_000, 2_000, 2, ContentTuning.none(), SEED);
            long smallest = Long.MAX_VALUE;
            long largest = 0;
            for (int cx = -60; cx < 60; cx++) {
                for (int cz = -60; cz < 60; cz++) {
                    for (SpaceObject object : fixture.planner().planCell(fixture.distribution(), cx, cz)) {
                        smallest = Math.min(smallest, object.radiusMetres());
                        largest = Math.max(largest, object.radiusMetres());
                    }
                }
            }
            assertEquals(6, smallest);
            assertEquals(40, largest);
        }

        @Test
        @DisplayName("cellIndex floors, including for negatives and at the edges")
        void cellIndex() {
            assertEquals(0, ObjectPlanner.cellIndex(0.0));
            assertEquals(0, ObjectPlanner.cellIndex(511.9));
            assertEquals(1, ObjectPlanner.cellIndex(512.0));
            assertEquals(-1, ObjectPlanner.cellIndex(-0.5));
            assertEquals(-1, ObjectPlanner.cellIndex(-512.0));
            assertEquals(-2, ObjectPlanner.cellIndex(-512.1));
        }
    }

    @Nested
    @DisplayName("generations and tuning")
    class GenerationsAndTuning {

        @Test
        @DisplayName("only generation 1 can be created, and anything else is GENERATION_UNSUPPORTED")
        void generations() {
            ContentCatalog catalog = fixture(500).catalog();
            assertTrue(ObjectPlanner.create(SEED, ObjectGeneration.G1, catalog).isAvailable());
            for (int unsupported : new int[] {0, 2, 99, -1}) {
                SpaceResult<ObjectPlanner> result = ObjectPlanner.create(SEED, unsupported, catalog);
                assertTrue(!result.isAvailable());
                assertEquals(SpaceFaultCode.GENERATION_UNSUPPORTED, result.fault().orElseThrow().code());
            }
        }

        @Test
        @DisplayName("a planner reports the seed and generation it was created with")
        void reports() {
            Fixture fixture = fixture(500);
            assertEquals(SEED, fixture.planner().spaceSeed());
            assertEquals(ObjectGeneration.G1, fixture.planner().generation());
        }

        @Test
        @DisplayName("a disabled type and a multiplier of zero plan nothing")
        void nothingWhenOff() {
            Fixture disabled = fixture(25_000, 4_000, 8, new ContentTuning(1_000, Set.of(ROCK)), SEED);
            Fixture zero = fixture(25_000, 4_000, 8, new ContentTuning(0, Set.of()), SEED);
            for (int cx = -10; cx <= 10; cx++) {
                for (int cz = -10; cz <= 10; cz++) {
                    assertEquals(List.of(), disabled.planner().planCell(disabled.distribution(), cx, cz));
                    assertEquals(List.of(), zero.planner().planCell(zero.distribution(), cx, cz));
                }
            }
        }
    }

    @Nested
    @DisplayName("curated objects")
    class Curated {

        private ContentCatalog catalogWithCurated() {
            ContentType type = new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                    OptionalLong.empty());
            CuratedObject first = new CuratedObject(new CelestialKey("voidcraft", "first_rock"), ROCK,
                    150_300, 128, -200, 24);
            ContentContents contents = new ContentContents(List.of(), List.of(), Map.of(), List.of(type),
                    List.of(), List.of(), List.of(first), ContentTuning.none(), ContentLimits.standard());
            return ContentCatalog.admit(contents, LAYOUT).catalog();
        }

        @Test
        @DisplayName("a curated object keeps its author's key, centred half a metre into its block, generation 0")
        void fields() {
            List<SpaceObject> curated = ObjectPlanner.curated(catalogWithCurated());
            assertEquals(1, curated.size());
            SpaceObject object = curated.get(0);
            assertEquals(new CelestialKey("voidcraft", "first_rock"), object.key());
            assertEquals(ROCK, object.type());
            assertEquals(ContentClass.ASTEROID, object.contentClass());
            assertEquals(150_300.5, object.position().x());
            assertEquals(128.5, object.position().y());
            assertEquals(-199.5, object.position().z());
            assertEquals(24, object.radiusMetres());
            assertEquals(0, object.generation());
        }

        @Test
        @DisplayName("its seed is stable and does not depend on any generation")
        void seedIsStable() {
            SpaceObject a = ObjectPlanner.curated(catalogWithCurated()).get(0);
            SpaceObject b = ObjectPlanner.curated(catalogWithCurated()).get(0);
            assertEquals(a.seed(), b.seed());
        }

        @Test
        @DisplayName("the instance method agrees with the static one, and the static one needs no planner")
        void staticAndInstance() {
            ContentCatalog catalog = catalogWithCurated();
            ObjectPlanner planner = ObjectPlanner.create(SEED, ObjectGeneration.G1, catalog).orElseThrow();
            assertEquals(ObjectPlanner.curated(catalog), planner.curated());
            assertTrue(!ObjectPlanner.create(SEED, 99, catalog).isAvailable());
            assertEquals(1, ObjectPlanner.curated(catalog).size());
        }
    }

    @Nested
    @DisplayName("the pinned algorithm")
    class Pinned {

        /** Cells (3,-4), (-12,7) and (0,0) of a fixed catalog and seed, rendered key|x|y|z|radius|seed. */
        private static final String G1_PLANS_THESE =
                "belt_rocks/g1/3.-4.0|1817.5|148.5|-2008.5|8|-1782818266272987099\n" +
                "belt_rocks/g1/3.-4.1|1982.5|126.5|-1859.5|14|6005603112610246312\n" +
                "belt_rocks/g1/-12.7.0|-5871.5|165.5|3688.5|22|-1375208394163811443\n" +
                "belt_rocks/g1/-12.7.1|-5824.5|245.5|3722.5|12|8948812251960650373\n" +
                "belt_rocks/g1/0.0.0|268.5|199.5|203.5|25|7959361715228916719\n" +
                "belt_rocks/g1/0.0.1|387.5|60.5|239.5|22|2921813392851795111\n";

        @Test
        @DisplayName("g1PlansThese: three fixed cells plan these exact objects, so changing G1 is a new generation")
        void g1PlansThese() {
            Fixture fixture = fixture(25_000, 1_500, 2, ContentTuning.none(), SEED);
            StringBuilder rendered = new StringBuilder();
            int[][] cells = {{3, -4}, {-12, 7}, {0, 0}};
            for (int[] cell : cells) {
                for (SpaceObject object : fixture.planner().planCell(fixture.distribution(), cell[0], cell[1])) {
                    rendered.append(object.key().path()).append('|')
                            .append(object.position().x()).append('|')
                            .append(object.position().y()).append('|')
                            .append(object.position().z()).append('|')
                            .append(object.radiusMetres()).append('|')
                            .append(object.seed()).append('\n');
                }
            }
            assertEquals(G1_PLANS_THESE, rendered.toString());
        }
    }

    @Nested
    @DisplayName("the planned-cell cache")
    class Cache {

        @Test
        @DisplayName("a second ask is a hit and returns an equal list")
        void hit() {
            Fixture fixture = fixture(25_000, 1_500, 2, ContentTuning.none(), SEED);
            PlannedCells cells = new PlannedCells(fixture.planner(), 16);
            List<SpaceObject> first = cells.cell(fixture.distribution(), 3, -4);
            List<SpaceObject> second = cells.cell(fixture.distribution(), 3, -4);
            assertEquals(first, second);
            assertEquals(1, cells.hits());
            assertEquals(1, cells.misses());
            assertEquals(1, cells.size());
            assertEquals(16, cells.capacity());
        }

        @Test
        @DisplayName("it never holds more than its capacity, and an evicted cell recomputes identically")
        void bounded() {
            Fixture fixture = fixture(25_000, 1_500, 2, ContentTuning.none(), SEED);
            PlannedCells cells = new PlannedCells(fixture.planner(), 8);
            List<SpaceObject> first = cells.cell(fixture.distribution(), 0, 0);
            List<List<SpaceObject>> others = new ArrayList<>();
            for (int i = 1; i <= 20; i++) {
                others.add(cells.cell(fixture.distribution(), i, 0));
                assertTrue(cells.size() <= 8);
            }
            long missesBefore = cells.misses();
            assertEquals(first, cells.cell(fixture.distribution(), 0, 0));
            assertEquals(missesBefore + 1, cells.misses(), "cell (0,0) should have been evicted and recomputed");
            assertNotEquals(others.get(0), first);
        }

        @Test
        @DisplayName("the least recently used cell goes first, not the oldest")
        void leastRecentlyUsed() {
            Fixture fixture = fixture(25_000, 1_500, 2, ContentTuning.none(), SEED);
            PlannedCells cells = new PlannedCells(fixture.planner(), 3);
            cells.cell(fixture.distribution(), 0, 0);
            cells.cell(fixture.distribution(), 1, 0);
            cells.cell(fixture.distribution(), 2, 0);
            cells.cell(fixture.distribution(), 0, 0);
            cells.cell(fixture.distribution(), 3, 0);
            long hitsBefore = cells.hits();
            cells.cell(fixture.distribution(), 0, 0);
            assertEquals(hitsBefore + 1, cells.hits(), "(0,0) was used recently and must have survived");
            long missesBefore = cells.misses();
            cells.cell(fixture.distribution(), 1, 0);
            assertEquals(missesBefore + 1, cells.misses(), "(1,0) was least recently used and must be gone");
        }

        @Test
        @DisplayName("a capacity below one is refused")
        void capacityMustBePositive() {
            Fixture fixture = fixture(500);
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> new PlannedCells(fixture.planner(), 0));
        }
    }
}
