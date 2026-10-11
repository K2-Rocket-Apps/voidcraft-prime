package dev.voidcraft.domain.content.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.LootStack;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LootTableTest {

    private static final Map<String, int[]> TABLE = Map.of(
            "voidcraft:component_parts", new int[] {1, 4},
            "voidcraft:console_parts", new int[] {1, 2},
            "voidcraft:fire_suppressant", new int[] {1, 3},
            "voidcraft:hull_plating", new int[] {4, 16},
            "voidcraft:power_conduit", new int[] {4, 16},
            "voidcraft:emergency_cable", new int[] {2, 8},
            "minecraft:iron_ingot", new int[] {2, 8});

    @Test
    @DisplayName("every chest holds two to four different stacks, each from the table and within its count")
    void stacks() {
        for (long seed = 0; seed < 500; seed++) {
            for (int chest = 0; chest < 3; chest++) {
                List<LootStack> stacks = LootTable.stacksFor(seed, chest);
                assertTrue(stacks.size() >= 2 && stacks.size() <= 4, "seed " + seed + " has " + stacks.size());
                Set<String> items = new HashSet<>();
                for (LootStack stack : stacks) {
                    int[] range = TABLE.get(stack.itemId());
                    assertTrue(range != null, "not in the table: " + stack.itemId());
                    assertTrue(stack.count() >= range[0] && stack.count() <= range[1], stack.toString());
                    assertTrue(items.add(stack.itemId()), "a repeated item in one chest: " + stack.itemId());
                }
            }
        }
    }

    @Test
    @DisplayName("the same seed and chest give the same loot, and the loot varies across seeds and chests")
    void deterministicAndVaried() {
        assertEquals(LootTable.stacksFor(42L, 1), LootTable.stacksFor(42L, 1));
        Set<List<LootStack>> distinct = new HashSet<>();
        for (long seed = 0; seed < 50; seed++) {
            distinct.add(LootTable.stacksFor(seed, 0));
        }
        assertTrue(distinct.size() > 25, "only " + distinct.size() + " distinct chests in 50");
        assertTrue(!LootTable.stacksFor(42L, 0).equals(LootTable.stacksFor(42L, 1)));
    }
}
