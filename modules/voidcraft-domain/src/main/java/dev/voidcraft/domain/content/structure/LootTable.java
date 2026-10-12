package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.LootStack;
import java.util.ArrayList;
import java.util.List;

/**
 * What a derelict's chests hold (a GAMEPLAY-VALUE ruling of Issue #38 slice 2): repair salvage and a little
 * iron, two to four different stacks a chest, drawn from the chest's seed.
 *
 * <p>The items are repair materials the mod already has, which is what a wreck would plausibly hold, and no
 * space-suit piece, so a derelict skips no progression. The table is a function of the seed and the chest's
 * index alone.
 */
final class LootTable {

    /** One kind of item and how many of it a stack holds, inclusive. */
    private record Entry(String itemId, int min, int max) {
    }

    private static final List<Entry> TABLE = List.of(
            new Entry("voidcraft:component_parts", 1, 4),
            new Entry("voidcraft:console_parts", 1, 2),
            new Entry("voidcraft:fire_suppressant", 1, 3),
            new Entry("voidcraft:hull_plating", 4, 16),
            new Entry("voidcraft:power_conduit", 4, 16),
            new Entry("voidcraft:emergency_cable", 2, 8),
            new Entry("minecraft:iron_ingot", 2, 8));

    private LootTable() {
    }

    /**
     * @param seed the object's seed
     * @param chest which chest of the object this is
     * @return two to four stacks of different items, in a fixed order
     */
    static List<LootStack> stacksFor(long seed, int chest) {
        long h = ContentRandom.mix(seed ^ ContentRandom.mix(0x5151L + chest));
        int stacks = 2 + (int) (ContentRandom.unit(h) * 3);
        List<Entry> pool = new ArrayList<>(TABLE);
        List<LootStack> loot = new ArrayList<>(stacks);
        for (int i = 0; i < stacks; i++) {
            long draw = ContentRandom.mix(h + 0x9E3779B97F4A7C15L * (i + 1));
            Entry entry = pool.remove((int) (ContentRandom.unit(draw) * pool.size()));
            int spread = entry.max() - entry.min() + 1;
            int count = entry.min() + (int) (ContentRandom.unit(ContentRandom.mix(draw)) * spread);
            loot.add(new LootStack(entry.itemId(), count));
        }
        return List.copyOf(loot);
    }
}
