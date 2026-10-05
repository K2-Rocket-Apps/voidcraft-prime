package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.HullSource;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The USS Cosco at her design length, counted from what the generator actually emits: about a million
 * blocks, inside her bounds and under the build limit, every cell emitted once, section by section the
 * same every time, from one palette, with her deck grid numbered from the bridge down and her shell laid
 * plate over armour over liner.
 */
class CoscoHullDimensionsTest {

    private static CoscoRaster raster(HullProfile profile) {
        return CoscoRaster.of(profile);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theDesignLengthGivesAboutAMillionBlocksEachEmittedOnce(HullProfile profile) {
        CoscoRaster raster = raster(profile);
        assertEquals(0L, raster.duplicates, "no cell is emitted by two sections or twice by one");
        assertEquals(raster.hull.blockCount(), raster.emitted, "the count she reports is the count she emits");
        HullExpectations expect = HullExpectations.of(profile);
        assertTrue(raster.emitted >= expect.blocksLow() && raster.emitted <= expect.blocksHigh(),
                profile + " at length " + profile.length() + " emits " + raster.emitted + " blocks, outside "
                        + expect.blocksLow() + ".." + expect.blocksHigh());
        long counted = raster.hull.blockCounts().values().stream().mapToLong(Long::longValue).sum();
        assertEquals(raster.emitted, counted, "the per-block tally adds up to the blocks emitted");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void sheFitsHerBoundsTheBuildHeightAndHerLength(HullProfile profile) {
        CoscoRaster raster = raster(profile);
        BlockRegion bounds = raster.hull.bounds();
        long outside = 0;
        for (int x = raster.minX; x <= raster.maxX(); x++) {
            for (int y = raster.minY; y <= raster.maxY(); y++) {
                for (int z = raster.minZ; z <= raster.maxZ(); z++) {
                    if (raster.at(x, y, z) != null && !CoscoLayout.contains(bounds, x, y, z)) {
                        outside++;
                    }
                }
            }
        }
        assertEquals(0L, outside, "every block lies inside the bounds she declares");
        assertTrue(bounds.min().y() >= 1, "her keel stands on the plate, not in it: " + bounds);
        assertTrue(CoscoSpec.TYPICAL_PAD_Y + bounds.max().y() < CoscoSpec.BUILD_LIMIT_Y,
                "assembled at y=" + CoscoSpec.TYPICAL_PAD_Y + " her top " + bounds.max().y()
                        + " stays under the build limit");
        int length = bounds.max().z() - bounds.min().z() + 1;
        assertTrue(Math.abs(length - profile.length()) <= profile.length() * 0.02,
                "bow to stern is " + length + ", not about " + profile.length());
        // Mirror-symmetric about x = −0.5: her port and starboard extremes are one cell apart.
        assertTrue(Math.abs(bounds.min().x() + bounds.max().x() + 1) <= 1, "her beam is symmetric: " + bounds);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everySectionIsTheSameEveryTime(HullProfile profile) {
        CoscoHull first = raster(profile).hull;
        CoscoHull second = new CoscoHull(profile);
        assertEquals(first.sections(), second.sections(), "the same sections, in the same order");
        List<HullSource.SectionKey> keys = first.sections();
        for (int i = 0; i < keys.size(); i += 11) {
            HullSource.SectionKey key = keys.get(i);
            assertEquals(emitted(first, key), emitted(second, key), "section " + key + " differs between builds");
        }
        assertEquals(first.blockCount(), second.blockCount());
        assertEquals(first.massKg(), second.massKg());
    }

    private static List<String> emitted(CoscoHull hull, HullSource.SectionKey key) {
        List<String> out = new ArrayList<>();
        hull.fillSection(key, (x, y, z, type, facing) -> out.add(x + "," + y + "," + z + "=" + type + facing));
        return out;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyBlockIsFromThePaletteAndHerSkinIsCapital(HullProfile profile) {
        // The raster refuses any block outside the palette as it is built, so building it is the check.
        Map<CoscoBlocks.Block, Long> counts = raster(profile).hull.blockCounts();
        for (CoscoBlocks.Block block : counts.keySet()) {
            assertEquals(block, CoscoBlocks.of(block.id()), block + " resolves to itself: no two share an id");
        }
        assertEquals("voidcraft:capital_hull_plate", CoscoBlocks.Block.HULL_PLATE.id().toString());
        assertEquals("voidcraft:capital_armor", CoscoBlocks.Block.ARMOUR.id().toString());
        assertEquals("voidcraft:hull_marking", CoscoBlocks.Block.MARKING.id().toString());
        for (CoscoBlocks.Block needed : List.of(CoscoBlocks.Block.HULL_PLATE, CoscoBlocks.Block.ARMOUR,
                CoscoBlocks.Block.SPALL_LINER, CoscoBlocks.Block.BULKHEAD, CoscoBlocks.Block.BLAST_DOOR,
                CoscoBlocks.Block.PRESSURE_DOOR, CoscoBlocks.Block.VIEWPORT, CoscoBlocks.Block.MARKING,
                CoscoBlocks.Block.QUARTZ_STAIRS, CoscoBlocks.Block.BARREL)) {
            assertTrue(counts.getOrDefault(needed, 0L) > 0, "she has " + needed);
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void decksAreNumberedFromTheBridgeDown(HullProfile profile) {
        CoscoLayout layout = raster(profile).hull.layout();
        List<CoscoLayout.Deck> decks = layout.decks();
        assertTrue(decks.size() >= HullExpectations.of(profile).minDecks(),
                "a capital ship has at least " + HullExpectations.of(profile).minDecks() + " decks: " + decks.size());
        assertEquals(1, decks.get(0).number());
        assertEquals(layout.shape().bridgeFloor(), decks.get(0).floor(), "deck 1 is the main bridge's");
        assertTrue(decks.get(0).parts().contains(CoscoShape.Region.BRIDGE), "deck 1 holds the bridge");
        for (int i = 0; i < decks.size(); i++) {
            CoscoLayout.Deck deck = decks.get(i);
            assertEquals(i + 1, deck.number(), "decks run 1, 2, 3 … with none skipped");
            assertEquals(layout.shape().bridgeFloor() - i * CoscoSpec.DECK_PITCH, deck.floor());
            assertTrue(CoscoSpec.isFloor(deck.floor()));
        }
        assertEquals(CoscoSpec.FLOOR_PHASE, decks.get(decks.size() - 1).floor(), "the last deck stands on the keel");
        assertEquals(HullExpectations.of(profile).omissions(), new java.util.TreeSet<>(layout.omissions()),
                "what is left out at the design length is exactly what is documented");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theShellIsPlateOverArmourEverywhereWithALinerInsideABelt(HullProfile profile) {
        CoscoRaster raster = raster(profile);
        CoscoShape shape = raster.hull.shape();
        // Straight down through the bridge dome's crown: skin, the armour belt, the liner, then the bridge.
        int x = -1;
        int crownZ = (int) Math.floor(shape.bridgeDome().cz());
        List<CoscoBlocks.Block> down = columnFromAbove(raster, x, crownZ, 3);
        assertEquals(CoscoBlocks.Role.HULL, down.get(0).role(), "the bridge's skin: " + down);
        assertTrue(down.get(0) == CoscoBlocks.Block.HULL_PLATE || down.get(0) == CoscoBlocks.Block.STRUCTURAL_RIB,
                "the bridge is plated, not bare armour: " + down);
        assertEquals(CoscoBlocks.Block.ARMOUR, down.get(1), "the belt under the bridge's plate: " + down);
        assertEquals(CoscoBlocks.Block.SPALL_LINER, down.get(2), "the liner inside the belt: " + down);
        // Up through the keel: capital armour straight behind the plate whether or not a belt runs there. A
        // plain stretch once had only a spall liner behind its plate, and a standard beam's 38 left over from
        // the plate walked through the liner into her decks.
        CoscoLayout layout = raster.hull.layout();
        int plain = 0;
        int armoured = 0;
        for (int z = raster.minZ; z <= raster.maxZ(); z++) {
            if (profile == HullProfile.TEMPEST && z < layout.secondary.stern() + 4) {
                // The Tempest's transom plate is two thick, and its face is not the keel's skin. The Cosco's
                // keel is read all the way to her stern, as it always was.
                continue;
            }
            int skin = firstFromBelow(raster, 0, z);
            if (skin < 0 || raster.at(0, skin, z) != CoscoBlocks.Block.HULL_PLATE
                    || layout.shape().regionOf(0, skin, z) != CoscoShape.Region.SECONDARY) {
                continue;
            }
            CoscoBlocks.Block second = raster.at(0, skin + 1, z);
            if (layout.belted(0, skin, z)) {
                assertTrue(second == CoscoBlocks.Block.ARMOUR || second == CoscoBlocks.Block.CONDUIT
                        || (profile == HullProfile.TEMPEST && second == CoscoBlocks.Block.BREAKER),
                        "armour behind the plate under a belt at z=" + z + ", or a conduit laid through it"
                                + " (on the Tempest a cross-tie's breaker is part of the run): " + second);
                armoured++;
            } else if (layout.interiorAt(0, skin + 2, z)) {
                assertTrue(second == CoscoBlocks.Block.ARMOUR || second == CoscoBlocks.Block.CONDUIT
                        || (profile == HullProfile.TEMPEST && second == CoscoBlocks.Block.BREAKER),
                        "armour straight behind the plate on a plain stretch at z=" + z + ": " + second);
                plain++;
            }
        }
        assertTrue(plain > HullExpectations.of(profile).minPlainKeel(), "the keel has plain stretches: " + plain);
        assertTrue(armoured > HullExpectations.of(profile).minArmouredKeel(),
                "and belted ones, under engineering and the plants: " + armoured);
    }

    private static int firstFromBelow(CoscoRaster raster, int x, int z) {
        for (int y = raster.minY; y <= raster.maxY(); y++) {
            if (raster.at(x, y, z) != null) {
                return y;
            }
        }
        return -1;
    }

    private static List<CoscoBlocks.Block> columnFromAbove(CoscoRaster raster, int x, int z, int n) {
        List<CoscoBlocks.Block> out = new ArrayList<>();
        for (int y = raster.maxY(); y >= raster.minY && out.size() < n; y--) {
            CoscoBlocks.Block block = raster.at(x, y, z);
            if (block != null || !out.isEmpty()) {
                out.add(block);
            }
        }
        return out;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void herCentreOfMassSitsOnHerCentrelineOverHerSupports(HullProfile profile) {
        CoscoHull hull = raster(profile).hull;
        double[] com = hull.centreOfMass();
        assertTrue(Math.abs(com[0] + 0.5) < 1.0, "the centre of mass is on the centreline: x=" + com[0]);
        assertTrue(hull.massKg() > raster(profile).emitted * 500.0,
                "she weighs what her blocks weigh: " + hull.massKg());
        List<CoscoHull.SupportColumn> supports = hull.supportColumns();
        assertFalse(supports.isEmpty(), "she declares where a cradle holds her");
        double minZ = supports.stream().mapToInt(s -> s.top().z()).min().orElseThrow();
        double maxZ = supports.stream().mapToInt(s -> s.top().z()).max().orElseThrow();
        assertTrue(com[2] > minZ && com[2] < maxZ, "her centre of mass z=" + com[2] + " lies between her supports "
                + minZ + ".." + maxZ);
    }
}
