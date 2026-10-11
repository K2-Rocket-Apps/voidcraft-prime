package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselSpawn;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ADR-0111 D9: a vessel that asks to be built is admitted or refused whole, by name, and the rest still applies. */
class VesselCatalogTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");
    private static final CelestialKey TUG = new CelestialKey("test", "tug");
    private static final SkyAppearance LOOK = SkyAppearance.defaultFor(CelestialKind.PLANET);

    private static CelestialKey key(String path) {
        return new CelestialKey("test", path);
    }

    /** A hull 7 across and 14 long on the plate's layer and the one above it: x -3..3, y 0..1, z -7..6. */
    private static VesselTemplate tug(BlockTypeId block, int extra) {
        List<VesselTemplate.Block> blocks = new ArrayList<>();
        for (int x = -3; x <= 3; x++) {
            for (int z = -7; z <= 6; z++) {
                blocks.add(new VesselTemplate.Block(new BlockCell(x, 1, z), block, Optional.empty()));
            }
        }
        for (int i = 0; i < extra; i++) {
            blocks.add(new VesselTemplate.Block(new BlockCell(-3 + i % 7, 2 + i / 98, -7 + (i / 7) % 14), block,
                    Optional.empty()));
        }
        return new VesselTemplate(TUG, "Tug", blocks, List.of());
    }

    private static VesselTemplate tug() {
        return tug(HULL, 0);
    }

    private static VesselDeclaration vessel(String id, long x, long y, long z, BlockFacing bow) {
        return new VesselDeclaration(key(id), LOOK, Optional.of(new VesselSpawn(TUG, 1, x, y, z, bow)));
    }

    private static ContentContents contents(ContentLimits limits, List<VesselDeclaration> vessels,
            List<VesselTemplate> templates, List<CuratedObject> curated, List<ContentType> types) {
        return new ContentContents(List.of(), List.of(), Map.of(), types, List.of(), List.of(), curated,
                ContentTuning.none(), limits, vessels, templates);
    }

    private static ContentContents contents(List<VesselDeclaration> vessels) {
        return contents(ContentLimits.standard(), vessels, List.of(tug()), List.of(), List.of());
    }

    private static ContentType rock() {
        return new ContentType(key("rock"), ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                OptionalLong.empty());
    }

    private static ContentType fog() {
        return new ContentType(key("fog"), ContentClass.ANOMALY, 96, 96, SkyAppearance.ROCK_DARK, 4_000,
                OptionalLong.empty());
    }

    private static boolean refused(ContentCatalog.Admission admission, String id, SpaceFaultCode code) {
        return admission.refusals().stream().anyMatch(refusal -> refusal.kind().equals("vessel")
                && refusal.key().equals(key(id)) && refusal.code() == code);
    }

    private static String detail(ContentCatalog.Admission admission, String id) {
        return admission.refusals().stream().filter(refusal -> refusal.key().equals(key(id))).findFirst()
                .map(ContentCatalog.Refusal::detail).orElse("");
    }

    private static ContentCatalog.Admission admit(ContentContents contents) {
        return admit(contents, SlabBand.G1);
    }

    private static ContentCatalog.Admission admit(ContentContents contents, SlabBand band) {
        return ContentCatalog.admit(contents, LAYOUT, Set.of(), band,
                type -> !type.namespace().equals("nonexistent"));
    }

    @Test
    @DisplayName("a good vessel is admitted, and the catalog holds its template for the spawner")
    void admitted() {
        ContentCatalog.Admission admission = admit(contents(List.of(vessel("skiff", 150_000, 128, 900,
                BlockFacing.WEST))));
        assertEquals(List.of(), admission.refusals());
        assertEquals(List.of(key("skiff")),
                admission.catalog().vessels().stream().map(VesselDeclaration::key).toList());
        assertEquals(Optional.of(tug()), admission.catalog().template(TUG));
        assertEquals(Optional.empty(), admission.catalog().template(key("another")));
    }

    @Nested
    @DisplayName("what is refused, each by its code, with the rest of the content still admitted")
    class Refusals {

        @Test
        @DisplayName("a template that is not held")
        void unknownTemplate() {
            ContentContents contents = contents(ContentLimits.standard(),
                    List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.WEST)), List.of(), List.of(), List.of());
            ContentCatalog.Admission admission = admit(contents);
            assertTrue(refused(admission, "skiff", SpaceFaultCode.UNKNOWN_TYPE));
            assertTrue(detail(admission, "skiff").contains("test:tug"), detail(admission, "skiff"));
            assertEquals(List.of(), admission.catalog().vessels());
        }

        @Test
        @DisplayName("more blocks than max_vessel_blocks allows")
        void tooLarge() {
            ContentLimits limits = limits(8, 400, 2_048);
            VesselTemplate big = tug(HULL, 20);
            assertTrue(big.blockCount() > 98);
            ContentLimits tight = limits(8, big.blockCount() - 1, 2_048);
            ContentCatalog.Admission refusedOne = admit(contents(tight,
                    List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.WEST)), List.of(big), List.of(), List.of()));
            assertTrue(refused(refusedOne, "skiff", SpaceFaultCode.VESSEL_TOO_LARGE));
            assertTrue(detail(refusedOne, "skiff").contains(String.valueOf(big.blockCount())));
            ContentCatalog.Admission fits = admit(contents(limits,
                    List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.WEST)), List.of(big), List.of(), List.of()));
            assertEquals(List.of(), fits.refusals());
        }

        @Test
        @DisplayName("a block the game does not have is refused with the block named; a block it has is accepted")
        void unknownBlock() {
            VesselTemplate ghost = tug(new BlockTypeId("nonexistent", "block"), 0);
            ContentCatalog.Admission admission = admit(contents(ContentLimits.standard(),
                    List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.WEST)), List.of(ghost), List.of(),
                    List.of()));
            assertTrue(refused(admission, "skiff", SpaceFaultCode.UNKNOWN_BLOCK));
            assertTrue(detail(admission, "skiff").contains("nonexistent:block"), detail(admission, "skiff"));
            VesselTemplate stone = tug(new BlockTypeId("minecraft", "stone"), 0);
            assertEquals(List.of(), admit(contents(ContentLimits.standard(),
                    List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.WEST)), List.of(stone), List.of(),
                    List.of())).refusals());
        }

        @Test
        @DisplayName("five spawning vessels with the default max_spawned_vessels of 4: the fifth is refused, and "
                + "tracked vessels do not count")
        void tooMany() {
            List<VesselDeclaration> vessels = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                vessels.add(vessel("v" + i, 150_000 + 300L * i, 128, 900, BlockFacing.WEST));
            }
            vessels.add(new VesselDeclaration(key("tracked"), LOOK));
            ContentCatalog.Admission admission = admit(contents(vessels));
            assertTrue(refused(admission, "v4", SpaceFaultCode.REGISTRY_FULL));
            assertEquals(1, admission.refusals().size(), admission.refusals().toString());
            assertEquals(5, admission.catalog().vessels().size(), "four that spawn and the tracked one");
        }

        @Test
        @DisplayName("a hull that leaves the envelope once its length is counted")
        void outsideEnvelope() {
            long edge = LAYOUT.envelopeMetres();
            ContentCatalog.Admission admission = admit(contents(List.of(
                    vessel("at_the_edge", edge - 2, 128, 0, BlockFacing.SOUTH),
                    vessel("inside", edge - 100, 128, 0, BlockFacing.SOUTH))));
            assertTrue(refused(admission, "at_the_edge", SpaceFaultCode.OUTSIDE_ENVELOPE));
            assertEquals(List.of(key("inside")),
                    admission.catalog().vessels().stream().map(VesselDeclaration::key).toList());
        }

        @Test
        @DisplayName("a hull whose turned extent leaves the slab: one a block too high, and one a block sunk below "
                + "the bottom, with each edge exact")
        void outsideSlab() {
            ContentCatalog.Admission admission = admit(contents(List.of(
                    vessel("too_high", 150_000, 315, 0, BlockFacing.SOUTH),
                    vessel("too_low", 150_300, -61, 0, BlockFacing.SOUTH),
                    vessel("highest_ok", 150_600, 314, 0, BlockFacing.SOUTH),
                    vessel("lowest_ok", 150_900, -60, 0, BlockFacing.SOUTH))));
            assertTrue(refused(admission, "too_high", SpaceFaultCode.NOT_IN_SLAB));
            assertTrue(refused(admission, "too_low", SpaceFaultCode.NOT_IN_SLAB));
            assertEquals(List.of(key("highest_ok"), key("lowest_ok")),
                    admission.catalog().vessels().stream().map(VesselDeclaration::key).toList(),
                    "the edges are exact: a hull of y 0..1 may sit at 314 (top 315) and -60 (bottom -60)");
        }

        @Test
        @DisplayName("the band is the world's: y 400 and y -300 are refused in generation 1 and admitted in "
                + "generation 2, whose edges are as exact")
        void theBandIsTheWorlds() {
            // Four vessels at most spawn by default, so the edges are two sets of them.
            ContentContents tall = contents(List.of(
                    vessel("high", 150_000, 400, 0, BlockFacing.SOUTH),
                    vessel("low", 150_300, -300, 0, BlockFacing.SOUTH),
                    vessel("g2_top", 150_600, 634, 0, BlockFacing.SOUTH),
                    vessel("g2_over", 150_900, 635, 0, BlockFacing.SOUTH)));
            ContentContents deep = contents(List.of(
                    vessel("g2_bottom", 151_200, -380, 0, BlockFacing.SOUTH),
                    vessel("g2_under", 151_500, -381, 0, BlockFacing.SOUTH)));
            ContentCatalog.Admission first = admit(tall, SlabBand.G1);
            assertTrue(refused(first, "high", SpaceFaultCode.NOT_IN_SLAB));
            assertTrue(refused(first, "low", SpaceFaultCode.NOT_IN_SLAB));
            ContentCatalog.Admission second = admit(tall, SlabBand.G2);
            assertEquals(List.of(key("high"), key("low"), key("g2_top")),
                    second.catalog().vessels().stream().map(VesselDeclaration::key).toList());
            assertTrue(refused(second, "g2_over", SpaceFaultCode.NOT_IN_SLAB));
            ContentCatalog.Admission lower = admit(deep, SlabBand.G2);
            assertEquals(List.of(key("g2_bottom")),
                    lower.catalog().vessels().stream().map(VesselDeclaration::key).toList());
            assertTrue(refused(lower, "g2_under", SpaceFaultCode.NOT_IN_SLAB));
            assertEquals(SlabBand.G2, second.catalog().band());
        }
    }

    @Nested
    @DisplayName("site overlap")
    class Sites {

        @Test
        @DisplayName("a curated rock within 8 m of the hull is refused, one beyond is not, and an anomaly is not in "
                + "the way")
        void curatedObjects() {
            // The hull spans x 150,997..151,003 for a vessel at 151,000 facing south; a rock of radius 24 centred at
            // 151,030 reaches x 151,006, three metres from it, which is inside the 8 m margin.
            ContentContents base = contents(ContentLimits.standard(),
                    List.of(vessel("near", 151_000, 128, 900, BlockFacing.SOUTH),
                            vessel("far", 152_000, 128, 900, BlockFacing.SOUTH)),
                    List.of(tug()),
                    List.of(new CuratedObject(key("rock_a"), key("rock"), 151_030, 128, 900, 24),
                            new CuratedObject(key("rock_b"), key("rock"), 152_100, 128, 900, 24),
                            new CuratedObject(key("current"), key("fog"), 152_000, 128, 900, 96)),
                    List.of(rock(), fog()));
            ContentCatalog.Admission admission = admit(base);
            assertTrue(refused(admission, "near", SpaceFaultCode.SITE_OVERLAPS_CONTENT));
            assertTrue(detail(admission, "near").contains("test:rock_a"), detail(admission, "near"));
            assertEquals(List.of(key("far")),
                    admission.catalog().vessels().stream().map(VesselDeclaration::key).toList(),
                    "the far one clears its rock by more than 8 m and an anomaly's field is not blocks");
            assertEquals(3, admission.catalog().curated().size());
        }

        @Test
        @DisplayName("two vessels 10 m apart overlap with their 8 m margins: the second is refused, and the first kept")
        void otherVessels() {
            ContentCatalog.Admission admission = admit(contents(List.of(
                    vessel("first", 150_000, 128, 900, BlockFacing.SOUTH),
                    vessel("second", 150_010, 128, 900, BlockFacing.SOUTH),
                    vessel("third", 150_100, 128, 900, BlockFacing.SOUTH))));
            assertTrue(refused(admission, "second", SpaceFaultCode.SITE_OVERLAPS_CONTENT));
            assertEquals(List.of(key("first"), key("third")),
                    admission.catalog().vessels().stream().map(VesselDeclaration::key).toList());
        }

        @Test
        @DisplayName("the turn matters: a hull 14 long turned west reaches 7 m either way along x")
        void theTurnIsCounted() {
            ContentCatalog.Admission south = admit(contents(List.of(
                    vessel("a", 150_000, 128, 900, BlockFacing.SOUTH),
                    vessel("b", 150_020, 128, 900, BlockFacing.SOUTH))));
            ContentCatalog.Admission west = admit(contents(List.of(
                    vessel("a", 150_000, 128, 900, BlockFacing.WEST),
                    vessel("b", 150_020, 128, 900, BlockFacing.WEST))));
            // South: x -3..3, so the margins (8) leave 20 > 3 + 3 + 8 clear. West: x -7..6 (z becomes x), 14 > ...
            assertEquals(List.of(key("a"), key("b")),
                    south.catalog().vessels().stream().map(VesselDeclaration::key).toList());
            assertTrue(refused(west, "b", SpaceFaultCode.SITE_OVERLAPS_CONTENT));
        }
    }

    @Nested
    @DisplayName("the fingerprint")
    class Fingerprints {

        @Test
        @DisplayName("moves when a vessel that spawns is added, or its place, bow, revision or template changes, so a "
                + "reload notices")
        void movesWithEverySpawnField() {
            long none = admit(contents(List.of())).catalog().fingerprint();
            long base = admit(contents(List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.WEST)))).catalog()
                    .fingerprint();
            assertNotEquals(none, base);
            assertEquals(base, admit(contents(List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.WEST))))
                    .catalog().fingerprint(), "stable");
            assertNotEquals(base, admit(contents(List.of(vessel("skiff", 150_001, 128, 900, BlockFacing.WEST))))
                    .catalog().fingerprint());
            assertNotEquals(base, admit(contents(List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.NORTH))))
                    .catalog().fingerprint());
            VesselDeclaration second = new VesselDeclaration(key("skiff"), LOOK,
                    Optional.of(new VesselSpawn(TUG, 2, 150_000, 128, 900, BlockFacing.WEST)));
            assertNotEquals(base, admit(contents(List.of(second))).catalog().fingerprint());
            ContentContents otherTemplate = contents(ContentLimits.standard(),
                    List.of(vessel("skiff", 150_000, 128, 900, BlockFacing.WEST)),
                    List.of(tug(new BlockTypeId("voidcraft", "other_plating"), 0)), List.of(), List.of());
            assertNotEquals(base, admit(otherTemplate).catalog().fingerprint());
        }

        @Test
        @DisplayName("a tracked vessel with no spawn is admitted and holds no template (that its fingerprint is what "
                + "slice 3 made it is pinned by ContentCatalogTest's and SpaceContentFilesTest's frozen values)")
        void aTrackedVesselHoldsNoTemplate() {
            ContentContents tracked = contents(List.of(new VesselDeclaration(key("tracked"), LOOK)));
            ContentCatalog.Admission admission = admit(tracked);
            assertEquals(List.of(), admission.refusals());
            assertEquals(Optional.empty(), admission.catalog().template(TUG));
        }
    }

    private static ContentLimits limits(int spawned, int blocks, int perTick) {
        ContentLimits base = ContentLimits.standard();
        return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(), base.maxCurated(),
                base.maxAddressableObjects(), base.projectedPerObserver(), base.plannedCellCache(),
                base.cellsPerQuery(), base.maxActiveObjects(), base.realizationBlocksPerTick(),
                base.activationRangeMetres(), base.ticketedChunks(), base.durableStateRecords(), base.maxVessels(),
                base.nakedEyeRangeMetres(), spawned, blocks, perTick);
    }
}
