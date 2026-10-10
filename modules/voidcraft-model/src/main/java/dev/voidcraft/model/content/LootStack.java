package dev.voidcraft.model.content;

import java.util.Objects;

/**
 * One stack of an item in a structure's loot (ADR-0109 D7).
 *
 * @param itemId the item's registry id, {@code namespace:path}
 * @param count how many, from one to 64
 */
public record LootStack(String itemId, int count) {

    /** The most one stack holds. */
    public static final int MAX_COUNT = 64;

    public LootStack {
        Objects.requireNonNull(itemId, "itemId");
        int colon = itemId.indexOf(':');
        if (colon <= 0 || colon == itemId.length() - 1) {
            throw new IllegalArgumentException("\"" + itemId + "\" is not an id of the form namespace:path");
        }
        if (count < 1 || count > MAX_COUNT) {
            throw new IllegalArgumentException("count must be in [1, " + MAX_COUNT + "], got " + count);
        }
    }
}
