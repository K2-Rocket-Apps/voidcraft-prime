package dev.voidcraft.model.economy;

import java.util.Objects;

/**
 * One item stack as the economy stores it: its id, count, and its full NBT as text ({@code ""} when it has none),
 * so a listed enchanted sword comes back exactly as it went in.
 *
 * @param itemId the item id
 * @param count how many, 1 to 64
 * @param nbt the stack's tag as SNBT, or {@code ""}
 */
public record ItemBlob(String itemId, int count, String nbt) {

    public ItemBlob {
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(nbt, "nbt");
        if (count < 1 || count > 64) {
            throw new IllegalArgumentException("a stack holds 1 to 64: " + count);
        }
    }
}
