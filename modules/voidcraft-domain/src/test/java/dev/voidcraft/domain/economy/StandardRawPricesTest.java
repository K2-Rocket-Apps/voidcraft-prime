package dev.voidcraft.domain.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The shipped hand table is anchored to one hour of normal mining. */
class StandardRawPricesTest {

    /**
     * One hour of normal branch mining at deepslate level with an iron or diamond pickaxe and no Fortune, as the
     * anchor means it. What it finds, sold to the server, must come to the anchor within ten percent.
     */
    static final Map<String, Double> MINING_HOUR = Map.ofEntries(
            Map.entry("minecraft:cobbled_deepslate", 1_200.0),
            Map.entry("minecraft:cobblestone", 300.0),
            Map.entry("minecraft:coal", 50.0),
            Map.entry("minecraft:raw_iron", 60.0),
            Map.entry("minecraft:raw_copper", 60.0),
            Map.entry("minecraft:raw_gold", 12.0),
            Map.entry("minecraft:redstone", 60.0),
            Map.entry("minecraft:lapis_lazuli", 40.0),
            Map.entry("minecraft:diamond", 6.0),
            Map.entry("minecraft:emerald", 0.5));

    @Test
    @DisplayName("an hour of normal mining sold to the server earns the anchor, within ten percent")
    void theMiningHourEarnsTheAnchor() {
        RawPrices raw = RawPrices.standard();
        long hour = PriceAnchor.STANDARD.hourUnits();
        double earned = 0;
        for (Map.Entry<String, Double> found : MINING_HOUR.entrySet()) {
            RawPrices.Entry entry = raw.entries().get(found.getKey());
            assertTrue(entry != null, "the mining hour finds " + found.getKey() + ", which has no hand price");
            earned += entry.unitPrice(hour) * found.getValue();
        }
        double ratio = earned / hour;
        assertTrue(ratio > 0.9 && ratio < 1.1, "a mining hour earns " + ratio + " of the anchor");
    }

    @Test
    @DisplayName("the hand table stays small: about fifty raw goods, a tag counting once")
    void theTableIsSmall() {
        RawPrices raw = RawPrices.standard();
        assertTrue(raw.entries().size() >= 40 && raw.entries().size() <= 80, raw.entries().size() + " entries");
        assertTrue(raw.excluded().contains("minecraft:bedrock"));
        assertTrue(raw.excluded().contains("minecraft:command_block"));
        assertTrue(raw.entries().containsKey("#minecraft:logs"));
    }

    @Test
    @DisplayName("the things named in the plan are all there: cobble, logs, iron, diamonds, sugar cane, mob drops")
    void thePlansGoodsArePriced() {
        RawPrices raw = RawPrices.standard();
        for (String item : new String[] {"minecraft:cobblestone", "minecraft:raw_iron", "minecraft:diamond",
            "minecraft:sugar_cane", "minecraft:wheat", "minecraft:rotten_flesh", "minecraft:bone",
            "minecraft:string", "minecraft:gunpowder", "minecraft:ender_pearl", "minecraft:blaze_rod",
            "minecraft:ancient_debris"}) {
            assertTrue(raw.entries().containsKey(item), item);
        }
        long hour = PriceAnchor.STANDARD.hourUnits();
        assertTrue(raw.entries().get("minecraft:diamond").unitPrice(hour)
                > 100 * raw.entries().get("minecraft:cobblestone").unitPrice(hour));
    }

    @Test
    @DisplayName("a bad line is refused by number")
    void badLinesAreNamed() {
        IllegalArgumentException bad = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> RawPrices.parse("floor 10\nminecraft:stone -3\n"));
        assertTrue(bad.getMessage().contains("line 2"), bad.getMessage());
        assertEquals(1, RawPrices.parse("floor 10\nminecraft:stone 3 # three an hour\n").entries().size());
    }
}
