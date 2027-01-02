package dev.voidcraft.domain.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.economy.PriceSource;
import dev.voidcraft.model.economy.PriceTable;
import dev.voidcraft.model.economy.RecipeBook;
import dev.voidcraft.model.economy.RecipeEdge;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Prices are set by hand for raw goods only; everything else follows from recipes. */
class PriceDeriverTest {

    private static final PriceAnchor ANCHOR = new PriceAnchor(1_000);
    private static final RawPrices RAW = RawPrices.parse(String.join("\n",
            "# test table",
            "minecraft:cobblestone 20000",
            "#minecraft:logs 400",
            "minecraft:diamond 12",
            "minecraft:raw_iron 80",
            "minecraft:milk_bucket 5",
            "minecraft:iron_ingot_from_nowhere 1",
            "floor 40000",
            "exclude minecraft:bedrock"));

    private static final List<String> ITEMS = List.of("minecraft:cobblestone", "minecraft:oak_log",
            "minecraft:birch_log", "minecraft:oak_planks", "minecraft:birch_planks", "minecraft:stick",
            "minecraft:stone", "minecraft:furnace", "minecraft:raw_iron", "minecraft:iron_ingot",
            "minecraft:iron_block",
            "minecraft:diamond", "minecraft:diamond_pickaxe", "minecraft:iron_ore", "minecraft:poppy",
            "minecraft:bedrock", "minecraft:bucket", "minecraft:milk_bucket", "minecraft:cake");

    private static RecipeBook book() {
        return new RecipeBook(ITEMS, Map.of("minecraft:logs", Set.of("minecraft:oak_log", "minecraft:birch_log")),
                Map.of("minecraft:milk_bucket", "minecraft:bucket"), List.of(
                        edge("minecraft:oak_planks", 4, slot("minecraft:oak_log")),
                        edge("minecraft:birch_planks", 4, slot("minecraft:birch_log")),
                        edge("minecraft:stick", 4, slot("minecraft:oak_planks", "minecraft:birch_planks"),
                                slot("minecraft:oak_planks", "minecraft:birch_planks")),
                        edge("minecraft:stone", 1, slot("minecraft:cobblestone")),
                        edge("minecraft:furnace", 1, repeat(8, "minecraft:cobblestone")),
                        edge("minecraft:iron_ingot", 1, slot("minecraft:raw_iron")),
                        edge("minecraft:iron_ingot", 1, slot("minecraft:iron_ore")),
                        edge("minecraft:iron_block", 1, repeat(9, "minecraft:iron_ingot")),
                        edge("minecraft:iron_ingot", 9, slot("minecraft:iron_block")),
                        edge("minecraft:bucket", 1, repeat(3, "minecraft:iron_ingot")),
                        edge("minecraft:cake", 1, slot("minecraft:milk_bucket"), slot("minecraft:stick")),
                        edge("minecraft:diamond_pickaxe", 1, slot("minecraft:diamond"), slot("minecraft:diamond"),
                                slot("minecraft:diamond"), slot("minecraft:stick"), slot("minecraft:stick")),
                        edge("minecraft:bedrock", 1, slot("minecraft:cobblestone"))));
    }

    private static PriceTable derive(PriceAnchor anchor) {
        return PriceDeriver.derive(book(), RAW, anchor, Set.of());
    }

    @Test
    @DisplayName("a hand price is the anchor hour divided by how many a player gathers in an hour")
    void handPricesComeFromTheAnchor() {
        PriceTable table = derive(ANCHOR);
        assertEquals(1_000L * PriceTable.SCALE / 12, table.unitPrice("minecraft:diamond"));
        assertEquals(1_000L * PriceTable.SCALE / 20_000, table.unitPrice("minecraft:cobblestone"));
        assertEquals(PriceSource.HAND, table.source("minecraft:diamond"));
        assertEquals(1_000L * PriceTable.SCALE / 400, table.unitPrice("minecraft:birch_log"),
                "a tag entry prices each");
    }

    @Test
    @DisplayName("a crafted item costs its ingredients plus a bonus between 5 and 9 percent")
    void craftedItemsCostTheirRecipeAndABonus() {
        PriceTable table = derive(ANCHOR);
        double parts = 3.0 * table.unitPrice("minecraft:diamond") + 2.0 * table.unitPrice("minecraft:stick");
        long pick = table.unitPrice("minecraft:diamond_pickaxe");
        assertTrue(pick >= Math.floor(parts * 1.05) && pick <= Math.ceil(parts * 1.09), pick + " for " + parts);
        assertEquals(PriceSource.RECIPE, table.source("minecraft:diamond_pickaxe"));
        double planks = table.unitPrice("minecraft:oak_log") / 4.0;
        long oak = table.unitPrice("minecraft:oak_planks");
        assertTrue(oak > planks * 1.049 && oak < planks * 1.091, oak + " for " + planks);
    }

    @Test
    @DisplayName("two items made the same way come out at slightly different prices")
    void identicalRecipesGiveDifferentPrices() {
        PriceTable table = derive(ANCHOR);
        assertNotEquals(table.unitPrice("minecraft:oak_planks"), table.unitPrice("minecraft:birch_planks"));
    }

    @Test
    @DisplayName("a recipe cycle (ingot to block to ingot) never lowers a price, and the cheapest recipe wins")
    void cyclesDoNotLowerPrices() {
        PriceTable table = derive(ANCHOR);
        long raw = table.unitPrice("minecraft:raw_iron");
        long ingot = table.unitPrice("minecraft:iron_ingot");
        assertTrue(ingot > raw * 1.049 && ingot < raw * 1.091);
        assertTrue(table.unitPrice("minecraft:iron_block") > 9 * ingot);
    }

    @Test
    @DisplayName("an ore block with no hand price is worth 90 percent of what it smelts into")
    void oreBlocksAreSalvagePriced() {
        PriceTable table = derive(ANCHOR);
        assertEquals(PriceSource.SALVAGE, table.source("minecraft:iron_ore"));
        long raw = table.unitPrice("minecraft:raw_iron");
        assertEquals(Math.round(raw * (1000 + CraftBonus.permille("minecraft:iron_ingot")) / 1000.0),
                table.unitPrice("minecraft:iron_ingot"), "the ore's salvage price must not lower the ingot");
        assertEquals(Math.round(table.unitPrice("minecraft:iron_ingot") * 0.9),
                table.unitPrice("minecraft:iron_ore"));
    }

    @Test
    @DisplayName("a container left over by a recipe is taken off its cost")
    void remaindersAreCredited() {
        PriceTable table = derive(ANCHOR);
        double parts = table.unitPrice("minecraft:milk_bucket") - table.unitPrice("minecraft:bucket")
                + table.unitPrice("minecraft:stick");
        long cake = table.unitPrice("minecraft:cake");
        assertTrue(cake >= Math.floor(parts * 1.05) && cake <= Math.ceil(parts * 1.09), cake + " for " + parts);
    }

    @Test
    @DisplayName("anything else still sells, at the floor; an excluded item never sells")
    void everythingElseSellsAtTheFloor() {
        PriceTable table = derive(ANCHOR);
        assertEquals(PriceSource.FLOOR, table.source("minecraft:poppy"));
        assertEquals(1_000L * PriceTable.SCALE / 40_000, table.unitPrice("minecraft:poppy"));
        assertFalse(table.sellable("minecraft:bedrock"));
        assertEquals(0, table.unitPrice("minecraft:bedrock"));
        assertFalse(table.sellable("minecraft:not_an_item"));
        assertTrue(table.sellable("minecraft:poppy"));
    }

    @Test
    @DisplayName("an item excluded by the server (a spawn egg) never sells, whatever its recipes")
    void serverExclusions() {
        PriceTable table = PriceDeriver.derive(book(), RAW, ANCHOR, Set.of("minecraft:furnace"));
        assertFalse(table.sellable("minecraft:furnace"));
    }

    @Test
    @DisplayName("every price follows the one anchor: double it and every price doubles")
    void everythingScalesWithTheAnchor() {
        PriceTable once = derive(ANCHOR);
        PriceTable twice = derive(new PriceAnchor(2_000));
        for (String item : ITEMS) {
            long a = once.unitPrice(item);
            long b = twice.unitPrice(item);
            assertTrue(Math.abs(b - 2 * a) <= Math.max(2, a / 50_000), item + ": " + a + " then " + b);
        }
    }

    /** Each part is one slot (a list of ids) or several slots ({@link #repeat}). */
    private static RecipeEdge edge(String output, int count, Object... parts) {
        List<List<String>> slots = new java.util.ArrayList<>();
        for (Object part : parts) {
            if (part instanceof Slots several) {
                slots.addAll(several.slots());
            } else {
                slots.add(castSlot(part));
            }
        }
        return new RecipeEdge(output, count, slots);
    }

    @SuppressWarnings("unchecked")
    private static List<String> castSlot(Object part) {
        return (List<String>) part;
    }

    private static List<String> slot(String... items) {
        return List.of(items);
    }

    private record Slots(List<List<String>> slots) {
    }

    private static Slots repeat(int times, String item) {
        return new Slots(java.util.Collections.nCopies(times, List.of(item)));
    }
}
