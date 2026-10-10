package dev.voidcraft.domain.content.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DerelictBlueprintTest {

    private static final long GOLDEN_SEED = 12_345L;

    @Test
    @DisplayName("the same seed and radius give the same wreck cell for cell, loot included")
    void deterministic() {
        DerelictBlueprint a = new DerelictBlueprint(GOLDEN_SEED, 24);
        DerelictBlueprint b = new DerelictBlueprint(GOLDEN_SEED, 24);
        BlockBox box = a.bounds();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    assertEquals(a.materialAt(x, y, z), b.materialAt(x, y, z), x + "," + y + "," + z);
                    assertEquals(a.lootAt(x, y, z), b.lootAt(x, y, z), x + "," + y + "," + z);
                }
            }
        }
    }

    @Test
    @DisplayName("nothing is farther than the radius")
    void boundedByTheRadius() {
        for (long radius : new long[] {16, 24, 26, 128}) {
            assertTrue(Cells.allWithin(new DerelictBlueprint(9L, radius), radius), "radius " + radius);
        }
    }

    @Test
    @DisplayName("a wreck is the same station, damaged: fewer blocks, some of them slag, and it leaks")
    void damaged() {
        for (long seed : new long[] {1L, 2L, 3L, 4L, 5L, GOLDEN_SEED}) {
            StationBlueprint intact = new StationBlueprint(seed, 28);
            DerelictBlueprint wreck = new DerelictBlueprint(seed, 28);
            Map<SpaceMaterial, Long> wrecked = Cells.census(wreck);
            assertTrue(Cells.total(wrecked) < Cells.total(Cells.census(intact)), "seed " + seed);
            assertTrue(wrecked.getOrDefault(SpaceMaterial.SLAG, 0L) > 0, "seed " + seed + " has no slag");
            assertFalse(wrecked.containsKey(SpaceMaterial.HULL_WINDOW), "a wreck's windows are gone");
            assertTrue(Cells.floodFromOrigin(wreck).escaped(), "seed " + seed + " is still airtight");
        }
    }

    @Test
    @DisplayName("a wreck holds one to three chests, each standing on a floor and each with salvage")
    void chests() {
        for (long seed = 1; seed <= 40; seed++) {
            DerelictBlueprint wreck = new DerelictBlueprint(seed, 24);
            List<int[]> chests = new ArrayList<>();
            BlockBox box = wreck.bounds();
            for (int x = box.minX(); x <= box.maxX(); x++) {
                for (int y = box.minY(); y <= box.maxY(); y++) {
                    for (int z = box.minZ(); z <= box.maxZ(); z++) {
                        if (wreck.materialAt(x, y, z).equals(Optional.of(SpaceMaterial.LOOT_CHEST))) {
                            chests.add(new int[] {x, y, z});
                            assertTrue(wreck.lootAt(x, y, z).isPresent(), "a chest with no loot, seed " + seed);
                            assertTrue(wreck.materialAt(x, y - 1, z).isPresent(),
                                    "a chest over nothing, seed " + seed);
                        } else {
                            assertEquals(Optional.empty(), wreck.lootAt(x, y, z), "loot where there is no chest");
                        }
                    }
                }
            }
            assertTrue(chests.size() >= 1 && chests.size() <= 3, "seed " + seed + " has " + chests.size());
        }
    }

    @Test
    @DisplayName("a radius below 16 m cannot be built and is refused")
    void tooSmall() {
        assertThrows(IllegalArgumentException.class, () -> new DerelictBlueprint(1L, 15));
    }

    @Test
    @DisplayName("G-pin: the wreck of seed 12345 and radius 24 has these exact block counts and this loot")
    void golden() {
        DerelictBlueprint wreck = new DerelictBlueprint(GOLDEN_SEED, 24);
        Map<SpaceMaterial, Long> census = Cells.census(wreck);
        assertEquals(3_499L, Cells.total(census));
        assertEquals(1_751L, census.get(SpaceMaterial.HULL_PLATE));
        assertEquals(879L, census.get(SpaceMaterial.HULL_RIB));
        assertEquals(9L, census.get(SpaceMaterial.HULL_LIGHT));
        assertEquals(414L, census.get(SpaceMaterial.WALKWAY));
        assertEquals(444L, census.get(SpaceMaterial.SLAG));
        assertEquals(2L, census.get(SpaceMaterial.LOOT_CHEST));
        assertEquals(List.of(
                new DerelictBlueprint.Chest(-18, -1, -3, List.of(new LootStack("voidcraft:hull_plating", 16),
                        new LootStack("voidcraft:power_conduit", 7))),
                new DerelictBlueprint.Chest(3, -1, 18, List.of(new LootStack("voidcraft:component_parts", 1),
                        new LootStack("voidcraft:hull_plating", 5), new LootStack("voidcraft:power_conduit", 16),
                        new LootStack("voidcraft:console_parts", 2)))), wreck.chests());
        assertNotEquals(census, Cells.census(new DerelictBlueprint(GOLDEN_SEED + 1, 24)));
    }
}
