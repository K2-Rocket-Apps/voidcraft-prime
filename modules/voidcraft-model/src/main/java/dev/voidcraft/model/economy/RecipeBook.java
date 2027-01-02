package dev.voidcraft.model.economy;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Everything the price derivation reads from the game: every item id, the item tags a hand price may name, the
 * container a crafting ingredient leaves behind (a milk bucket leaves a bucket), and the recipes.
 *
 * @param items every registered item id
 * @param tags tag id (without {@code #}) to the item ids it holds
 * @param remainders item id to the item it leaves in the grid when crafted with
 * @param recipes every recipe the economy understands
 */
public record RecipeBook(List<String> items, Map<String, Set<String>> tags, Map<String, String> remainders,
        List<RecipeEdge> recipes) {

    public RecipeBook {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        tags = Map.copyOf(tags);
        remainders = Map.copyOf(remainders);
        recipes = List.copyOf(recipes);
    }
}
