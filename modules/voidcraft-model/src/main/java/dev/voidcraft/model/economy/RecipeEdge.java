package dev.voidcraft.model.economy;

import java.util.List;
import java.util.Objects;

/**
 * One way to make an item, as the economy sees a recipe: what comes out, how many, and for each ingredient slot
 * the items that may fill it. Crafting, smelting, stonecutting and smithing all reduce to this.
 *
 * @param output the item id made
 * @param outputCount how many one use of the recipe makes, at least 1
 * @param slots one entry per ingredient slot, each the ids that may fill it (none empty)
 */
public record RecipeEdge(String output, int outputCount, List<List<String>> slots) {

    public RecipeEdge {
        Objects.requireNonNull(output, "output");
        if (outputCount < 1) {
            throw new IllegalArgumentException("a recipe makes at least one item: " + output);
        }
        slots = slots.stream().map(List::copyOf).toList();
        for (List<String> slot : slots) {
            if (slot.isEmpty()) {
                throw new IllegalArgumentException("an empty ingredient slot in the recipe for " + output);
            }
        }
    }
}
