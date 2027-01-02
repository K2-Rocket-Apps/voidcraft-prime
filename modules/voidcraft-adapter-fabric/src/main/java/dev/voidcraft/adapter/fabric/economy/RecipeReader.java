package dev.voidcraft.adapter.fabric.economy;

import dev.voidcraft.model.economy.RecipeBook;
import dev.voidcraft.model.economy.RecipeEdge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;

/**
 * Reads what the price derivation needs from the game: every item, the item tags, the containers recipes leave
 * behind, and each recipe as an output with its ingredient slots. Crafting, cooking and stonecutting recipes give
 * their ingredients; a smithing transform is asked item by item which fill its template, base and addition. Special
 * recipes (fireworks, map copies, banner patterns) and recipes with no fixed result are left out.
 */
public final class RecipeReader {

    private RecipeReader() {
    }

    /**
     * @param recipes the server's loaded recipes
     * @param access the server's registries
     * @return the book
     */
    public static RecipeBook read(Collection<Recipe<?>> recipes, RegistryAccess access) {
        List<String> items = new ArrayList<>();
        Map<String, String> remainders = new HashMap<>();
        List<Item> all = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            String id = id(item);
            items.add(id);
            all.add(item);
            Item left = item.getCraftingRemainingItem();
            if (left != null) {
                remainders.put(id, id(left));
            }
        }
        Map<String, Set<String>> tags = new HashMap<>();
        BuiltInRegistries.ITEM.getTags().forEach(pair -> {
            Set<String> held = new LinkedHashSet<>();
            pair.getSecond().forEach(holder -> held.add(id(holder.value())));
            tags.put(pair.getFirst().location().toString(), held);
        });
        List<RecipeEdge> edges = new ArrayList<>();
        for (Recipe<?> recipe : recipes) {
            if (recipe.isSpecial()) {
                continue;
            }
            ItemStack result;
            try {
                result = recipe.getResultItem(access);
            } catch (RuntimeException unsupported) {
                continue;
            }
            if (result == null || result.isEmpty()) {
                continue;
            }
            List<List<String>> slots = new ArrayList<>();
            if (recipe instanceof SmithingTransformRecipe smithing) {
                slots.add(matching(all, smithing::isTemplateIngredient));
                slots.add(matching(all, smithing::isBaseIngredient));
                slots.add(matching(all, smithing::isAdditionIngredient));
            } else {
                for (Ingredient ingredient : recipe.getIngredients()) {
                    if (ingredient.isEmpty()) {
                        continue;
                    }
                    List<String> slot = new ArrayList<>();
                    for (ItemStack stack : ingredient.getItems()) {
                        slot.add(id(stack.getItem()));
                    }
                    slots.add(slot);
                }
            }
            if (slots.isEmpty() || slots.stream().anyMatch(List::isEmpty)) {
                continue;
            }
            edges.add(new RecipeEdge(id(result.getItem()), result.getCount(), slots));
        }
        return new RecipeBook(items, tags, remainders, edges);
    }

    /** @return the items the server never buys beyond the hand table's list: every spawn egg */
    public static Set<String> serverExcluded() {
        Set<String> excluded = new LinkedHashSet<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item instanceof SpawnEggItem) {
                excluded.add(id(item));
            }
        }
        return excluded;
    }

    private static List<String> matching(List<Item> all, java.util.function.Predicate<ItemStack> test) {
        List<String> out = new ArrayList<>();
        for (Item item : all) {
            if (test.test(new ItemStack(item))) {
                out.add(id(item));
            }
        }
        return out;
    }

    static String id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }
}
