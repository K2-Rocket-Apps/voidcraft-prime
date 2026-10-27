package dev.voidcraft.application.match;

import java.util.Objects;

/**
 * One stack of a match kit (Issue #316): an item by its registry id, such as {@code voidcraft:conduit_splicer}, and how
 * many. Every kit item is marked as the match's own when it is given, so it can be taken back and kept in the match.
 *
 * @param id the item's registry id, {@code namespace:path}
 * @param count how many, 1 to 64
 */
public record KitItem(String id, int count) {

    public KitItem {
        Objects.requireNonNull(id, "id");
        if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("not an item id: " + id);
        }
        if (count < 1 || count > 64) {
            throw new IllegalArgumentException("a kit stack is 1 to 64 items, not " + count);
        }
    }
}
