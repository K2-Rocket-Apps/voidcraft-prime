package dev.voidcraft.domain.economy;

import dev.voidcraft.model.economy.PriceSource;
import dev.voidcraft.model.economy.PriceTable;
import dev.voidcraft.model.economy.RecipeBook;
import dev.voidcraft.model.economy.RecipeEdge;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the hand-set raw prices and the game's recipes into a price for every item.
 *
 * <ol>
 * <li><b>Hand</b>: a raw good's price is its share of a mining hour ({@link RawPrices}).</li>
 * <li><b>Recipe</b>: an item that can be made costs its cheapest recipe (the cheapest filler of each slot, less any
 * container the slot leaves behind) divided by the recipe's output, plus {@link CraftBonus}. Because every step adds
 * at least five percent, a cycle (ingot to block and back) can only raise a price, so the cheapest recipe is found by
 * repeated relaxation and the loop ends.</li>
 * <li><b>Salvage</b>: an item nothing makes, but which turns into something priced by itself alone (an iron ore block
 * smelts into an ingot), is worth {@value #SALVAGE_PERMILLE} permille of what it turns into. Recipes are then relaxed
 * again, since salvage prices can open new ones.</li>
 * <li><b>Floor</b>: anything still unpriced sells at the table's floor price, so every block and item sells.</li>
 * </ol>
 *
 * Excluded items (the table's and the server's: creative-only blocks, spawn eggs) never get a price, and never
 * price anything made from them.
 */
public final class PriceDeriver {

    /** What an item worth only what it turns into sells for, in permille of that. */
    public static final int SALVAGE_PERMILLE = 900;

    private static final int ROUNDS = 8;

    private PriceDeriver() {
    }

    /**
     * @param book the game's items, tags and recipes
     * @param raw the hand-set prices
     * @param anchor the mining hour
     * @param serverExcluded further items the server never buys
     * @return the price of every item
     */
    public static PriceTable derive(RecipeBook book, RawPrices raw, PriceAnchor anchor, Set<String> serverExcluded) {
        Set<String> known = new HashSet<>(book.items());
        Set<String> excluded = new HashSet<>(raw.excluded());
        excluded.addAll(serverExcluded);
        Map<String, Long> prices = new HashMap<>();
        Map<String, PriceSource> sources = new HashMap<>();
        long hour = anchor.hourUnits();

        for (RawPrices.Entry entry : raw.entries().values()) {
            if (entry.tag()) {
                for (String item : book.tags().getOrDefault(entry.key().substring(1), Set.of())) {
                    hand(item, entry, hour, known, excluded, prices, sources);
                }
            }
        }
        for (RawPrices.Entry entry : raw.entries().values()) {
            if (!entry.tag()) {
                hand(entry.key(), entry, hour, known, excluded, prices, sources);
            }
        }

        List<RecipeEdge> usable = new ArrayList<>();
        for (RecipeEdge recipe : book.recipes()) {
            if (known.contains(recipe.output()) && !excluded.contains(recipe.output())
                    && sources.get(recipe.output()) != PriceSource.HAND) {
                usable.add(recipe);
            }
        }
        for (int round = 0; round < ROUNDS; round++) {
            relax(usable, book.remainders(), prices, sources, known.size() + 1);
            if (!salvage(book, excluded, prices, sources)) {
                break;
            }
        }

        long floor = Math.max(1, Math.round(hour / raw.floorPerHour()));
        for (String item : book.items()) {
            if (!excluded.contains(item) && !prices.containsKey(item)) {
                prices.put(item, floor);
                sources.put(item, PriceSource.FLOOR);
            }
        }
        for (String item : excluded) {
            prices.remove(item);
            sources.remove(item);
        }
        return new PriceTable(new LinkedHashMap<>(prices), sources);
    }

    private static void hand(String item, RawPrices.Entry entry, long hour, Set<String> known, Set<String> excluded,
            Map<String, Long> prices, Map<String, PriceSource> sources) {
        if (known.contains(item) && !excluded.contains(item)) {
            prices.put(item, entry.unitPrice(hour));
            sources.put(item, PriceSource.HAND);
        }
    }

    private static void relax(List<RecipeEdge> recipes, Map<String, String> remainders, Map<String, Long> prices,
            Map<String, PriceSource> sources, int passes) {
        for (int pass = 0; pass < passes; pass++) {
            boolean changed = false;
            for (RecipeEdge recipe : recipes) {
                long cost = cost(recipe, remainders, prices);
                if (cost < 0) {
                    continue;
                }
                long price = withBonus(recipe.output(), cost, recipe.outputCount());
                Long current = prices.get(recipe.output());
                // A salvage price is derived from what the item turns into, so it may give an unpriced item its
                // first price but never lower one: iron ore priced from the ingot would otherwise spiral it down.
                if (current == null || (price < current && !usesSalvage(recipe, sources))) {
                    prices.put(recipe.output(), price);
                    sources.put(recipe.output(), PriceSource.RECIPE);
                    changed = true;
                }
            }
            if (!changed) {
                return;
            }
        }
    }

    private static boolean usesSalvage(RecipeEdge recipe, Map<String, PriceSource> sources) {
        for (List<String> slot : recipe.slots()) {
            for (String item : slot) {
                if (sources.get(item) == PriceSource.SALVAGE) {
                    return true;
                }
            }
        }
        return false;
    }

    /** @return the recipe's ingredient cost in units, or -1 when a slot has no priced filler */
    private static long cost(RecipeEdge recipe, Map<String, String> remainders, Map<String, Long> prices) {
        long total = 0;
        for (List<String> slot : recipe.slots()) {
            long cheapest = Long.MAX_VALUE;
            for (String item : slot) {
                Long price = prices.get(item);
                if (price == null) {
                    continue;
                }
                String left = remainders.get(item);
                long net = price - (left == null ? 0 : prices.getOrDefault(left, 0L));
                cheapest = Math.min(cheapest, Math.max(1, net));
            }
            if (cheapest == Long.MAX_VALUE) {
                return -1;
            }
            total = Math.addExact(total, cheapest);
        }
        return total;
    }

    private static long withBonus(String item, long cost, int count) {
        double each = (double) cost / count;
        return Math.max(1, Math.round(each * (1000 + CraftBonus.permille(item)) / 1000.0));
    }

    /** @return whether any item was given a salvage price */
    private static boolean salvage(RecipeBook book, Set<String> excluded, Map<String, Long> prices,
            Map<String, PriceSource> sources) {
        Map<String, Long> found = new HashMap<>();
        for (RecipeEdge recipe : book.recipes()) {
            Long out = prices.get(recipe.output());
            if (out == null || recipe.slots().isEmpty()) {
                continue;
            }
            String only = soleIngredient(recipe);
            if (only == null || prices.containsKey(only) || excluded.contains(only)) {
                continue;
            }
            long value = Math.max(1, Math.round((double) out * recipe.outputCount() / recipe.slots().size()
                    * SALVAGE_PERMILLE / 1000.0));
            found.merge(only, value, Math::min);
        }
        for (Map.Entry<String, Long> entry : found.entrySet()) {
            prices.put(entry.getKey(), entry.getValue());
            sources.put(entry.getKey(), PriceSource.SALVAGE);
        }
        return !found.isEmpty();
    }

    /** @return the one item every slot of the recipe takes, or null */
    private static String soleIngredient(RecipeEdge recipe) {
        String only = null;
        for (List<String> slot : recipe.slots()) {
            if (slot.size() != 1 || (only != null && !only.equals(slot.get(0)))) {
                return null;
            }
            only = slot.get(0);
        }
        return only;
    }
}
