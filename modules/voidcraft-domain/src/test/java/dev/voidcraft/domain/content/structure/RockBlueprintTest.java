package dev.voidcraft.domain.content.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.SpaceMaterial;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RockBlueprintTest {

    private static final long GOLDEN_SEED = 12_345L;

    @Test
    @DisplayName("the same seed and radius give the same rock cell for cell, and another seed another rock")
    void deterministic() {
        RockBlueprint a = new RockBlueprint(GOLDEN_SEED, 24);
        RockBlueprint b = new RockBlueprint(GOLDEN_SEED, 24);
        RockBlueprint other = new RockBlueprint(GOLDEN_SEED + 1, 24);
        assertEquals(a.bounds(), b.bounds());
        long differing = 0;
        long solid = 0;
        BlockBox box = a.bounds();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    Optional<SpaceMaterial> cell = a.materialAt(x, y, z);
                    assertEquals(cell, b.materialAt(x, y, z), x + "," + y + "," + z);
                    if (cell.isPresent()) {
                        solid++;
                    }
                    if (!cell.equals(other.materialAt(x, y, z))) {
                        differing++;
                    }
                }
            }
        }
        assertTrue(solid > 5_000, "a radius 24 rock is a few tens of thousands of blocks, got " + solid);
        assertTrue(differing > solid / 20, "a different seed changed only " + differing + " of " + solid);
    }

    @Test
    @DisplayName("no block is farther from the centre than the radius, and the bounds say so, up to 128 m")
    void boundedByTheRadius() {
        for (long radius : new long[] {6, 24, 40, 128}) {
            RockBlueprint rock = new RockBlueprint(7L, radius);
            BlockBox box = rock.bounds();
            assertTrue(box.minX() >= -radius && box.maxX() <= radius && box.minY() >= -radius
                    && box.maxY() <= radius && box.minZ() >= -radius && box.maxZ() <= radius, "radius " + radius);
            assertTrue(Cells.allWithin(rock, radius), "radius " + radius);
        }
    }

    @Test
    @DisplayName("a rock is solid: its middle is rock, and every material is used")
    void shape() {
        RockBlueprint rock = new RockBlueprint(GOLDEN_SEED, 40);
        assertTrue(rock.materialAt(0, 0, 0).isPresent());
        Map<SpaceMaterial, Long> census = Cells.census(rock);
        for (SpaceMaterial material : new SpaceMaterial[] {SpaceMaterial.ROCK_STONE, SpaceMaterial.ROCK_DEEP,
            SpaceMaterial.ROCK_TUFF, SpaceMaterial.ORE_IRON, SpaceMaterial.ORE_COPPER}) {
            assertTrue(census.getOrDefault(material, 0L) > 0, material + " never appears");
        }
        assertEquals(5, census.size(), "a rock uses only rock and ore: " + census);
        long total = Cells.total(census);
        double ore = (census.get(SpaceMaterial.ORE_IRON) + census.get(SpaceMaterial.ORE_COPPER)) / (double) total;
        assertTrue(ore > 0.005 && ore < 0.04, "ore is " + ore + " of the rock");
    }

    @Test
    @DisplayName("ore is buried: every cell within three blocks of an ore cell, in every direction, is rock, so the "
            + "nearest open space is at least four blocks away (review M3: a real distance check)")
    void oreIsBuried() {
        long oreCells = 0;
        for (long radius : new long[] {8, 12, 24, 40}) {
            for (long seed = 1; seed <= 4; seed++) {
                RockBlueprint rock = new RockBlueprint(seed * 7_919 + radius, radius);
                BlockBox box = rock.bounds();
                for (int x = box.minX(); x <= box.maxX(); x++) {
                    for (int y = box.minY(); y <= box.maxY(); y++) {
                        for (int z = box.minZ(); z <= box.maxZ(); z++) {
                            SpaceMaterial material = rock.materialAt(x, y, z).orElse(null);
                            if (material != SpaceMaterial.ORE_IRON && material != SpaceMaterial.ORE_COPPER) {
                                continue;
                            }
                            oreCells++;
                            assertEquals(Optional.empty(), nearestOpenWithin(rock, x, y, z, 3),
                                    "ore at " + x + "," + y + "," + z + " of radius " + radius + " has open space "
                                            + "within three blocks");
                        }
                    }
                }
            }
        }
        assertTrue(oreCells > 500, "the check saw " + oreCells + " ore cells");
    }

    private static Optional<String> nearestOpenWithin(RockBlueprint rock, int x, int y, int z, int blocks) {
        for (int dx = -blocks; dx <= blocks; dx++) {
            for (int dy = -blocks; dy <= blocks; dy++) {
                for (int dz = -blocks; dz <= blocks; dz++) {
                    if (rock.materialAt(x + dx, y + dy, z + dz).isEmpty()) {
                        return Optional.of("(" + (x + dx) + ", " + (y + dy) + ", " + (z + dz) + ")");
                    }
                }
            }
        }
        return Optional.empty();
    }

    @Test
    @DisplayName("how much of a rock is ore, measured: the share the guide quotes, small rocks having less because "
            + "they have fewer buried cells (review M3)")
    void oreShare() {
        double[] iron = new double[3];
        long[] radii = {12, 24, 40};
        for (int i = 0; i < radii.length; i++) {
            long ore = 0;
            long total = 0;
            for (long seed = 1; seed <= 6; seed++) {
                Map<SpaceMaterial, Long> census = Cells.census(new RockBlueprint(seed * 31 + radii[i], radii[i]));
                ore += census.getOrDefault(SpaceMaterial.ORE_IRON, 0L);
                total += Cells.total(census);
            }
            iron[i] = ore / (double) total;
        }
        assertTrue(iron[0] < iron[1] && iron[1] < iron[2], "iron share grows with the rock: "
                + java.util.Arrays.toString(iron));
        assertTrue(iron[2] > 0.005 && iron[2] < 0.014, "a radius 40 rock is " + iron[2] + " iron");
        assertTrue(iron[0] < 0.005, "a radius 12 rock is " + iron[0] + " iron");
    }

    @Test
    @DisplayName("the smallest rocks, measured: none has ore at 8 m radius or less, and six of 9 m have five ore "
            + "cells between them, which the guide and the ADR quote (review m-k: they said none under about 10 m)")
    void smallRocksHaveAlmostNoOre() {
        long[][] expected = {
                // radius, iron, copper, over seeds 1..6 as seed * 31 + radius, as the share test does
                {6, 0, 0}, {7, 0, 0}, {8, 0, 0}, {9, 2, 3}, {10, 6, 2}};
        for (long[] row : expected) {
            long iron = 0;
            long copper = 0;
            for (long seed = 1; seed <= 6; seed++) {
                Map<SpaceMaterial, Long> census = Cells.census(new RockBlueprint(seed * 31 + row[0], row[0]));
                iron += census.getOrDefault(SpaceMaterial.ORE_IRON, 0L);
                copper += census.getOrDefault(SpaceMaterial.ORE_COPPER, 0L);
            }
            assertEquals(row[1], iron, "iron in six rocks of radius " + row[0]);
            assertEquals(row[2], copper, "copper in six rocks of radius " + row[0]);
        }
    }

    @Test
    @DisplayName("what a player sees of a rock is mottled: its exposed blocks are stone, tuff and dark deepslate")
    void theSkinIsMottled() {
        RockBlueprint rock = new RockBlueprint(GOLDEN_SEED, 40);
        BlockBox box = rock.bounds();
        Map<SpaceMaterial, Long> exposed = new java.util.EnumMap<>(SpaceMaterial.class);
        int[][] axes = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    Optional<SpaceMaterial> cell = rock.materialAt(x, y, z);
                    if (cell.isEmpty()) {
                        continue;
                    }
                    for (int[] axis : axes) {
                        if (rock.materialAt(x + axis[0], y + axis[1], z + axis[2]).isEmpty()) {
                            exposed.merge(cell.get(), 1L, Long::sum);
                            break;
                        }
                    }
                }
            }
        }
        long total = exposed.values().stream().mapToLong(Long::longValue).sum();
        for (SpaceMaterial material : new SpaceMaterial[] {SpaceMaterial.ROCK_STONE, SpaceMaterial.ROCK_TUFF,
            SpaceMaterial.ROCK_DEEP}) {
            long share = exposed.getOrDefault(material, 0L);
            assertTrue(share > total / 10, material + " is only " + share + " of " + total + " exposed blocks");
        }
        assertEquals(3, exposed.size(), "no ore is exposed: " + exposed);
    }

    @Test
    @DisplayName("a rock is not a sphere: its surface is lumpy, so the radii at the six axis tips differ")
    void lumpy() {
        RockBlueprint rock = new RockBlueprint(GOLDEN_SEED, 40);
        int[] tips = new int[6];
        int[][] axes = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int i = 0; i < 6; i++) {
            int reach = 0;
            for (int step = 1; step <= 40; step++) {
                if (rock.materialAt(axes[i][0] * step, axes[i][1] * step, axes[i][2] * step).isPresent()) {
                    reach = step;
                }
            }
            tips[i] = reach;
        }
        long distinct = java.util.Arrays.stream(tips).distinct().count();
        assertTrue(distinct >= 3, "the six tips reach " + java.util.Arrays.toString(tips));
        assertFalse(java.util.Arrays.stream(tips).allMatch(tip -> tip == 40));
    }

    @Test
    @DisplayName("a rock has no loot")
    void noLoot() {
        RockBlueprint rock = new RockBlueprint(GOLDEN_SEED, 24);
        assertEquals(Optional.empty(), rock.lootAt(0, 0, 0));
    }

    @Test
    @DisplayName("the clearance shortcut changes no cell: three more rocks have the counts the brute-force version "
            + "gave (review m4)")
    void theShortcutIsExact() {
        long[][] seedAndRadius = {{7L, 12}, {31L, 16}, {99L, 40}};
        long[][] expected = {{1_133, 1_267, 487, 2, 1}, {3_669, 4_775, 1_268, 20, 18},
            {23_246, 89_062, 21_055, 1_123, 609}};
        for (int i = 0; i < seedAndRadius.length; i++) {
            Map<SpaceMaterial, Long> census = Cells.census(new RockBlueprint(seedAndRadius[i][0], seedAndRadius[i][1]));
            long[] counts = {census.get(SpaceMaterial.ROCK_STONE), census.get(SpaceMaterial.ROCK_DEEP),
                census.get(SpaceMaterial.ROCK_TUFF), census.get(SpaceMaterial.ORE_IRON),
                census.get(SpaceMaterial.ORE_COPPER)};
            assertEquals(java.util.Arrays.toString(expected[i]), java.util.Arrays.toString(counts),
                    "seed " + seedAndRadius[i][0] + " radius " + seedAndRadius[i][1]);
        }
    }

    @Test
    @DisplayName("G-pin: the rock of seed 12345 and radius 24 has these exact block counts")
    void golden() {
        Map<SpaceMaterial, Long> census = Cells.census(new RockBlueprint(GOLDEN_SEED, 24));
        assertEquals(22_715L, Cells.total(census));
        assertEquals(4_668L, census.get(SpaceMaterial.ROCK_STONE));
        assertEquals(12_188L, census.get(SpaceMaterial.ROCK_DEEP));
        assertEquals(5_678L, census.get(SpaceMaterial.ROCK_TUFF));
        assertEquals(117L, census.get(SpaceMaterial.ORE_IRON));
        assertEquals(64L, census.get(SpaceMaterial.ORE_COPPER));
        assertNotEquals(census, Cells.census(new RockBlueprint(GOLDEN_SEED + 1, 24)));
    }
}
