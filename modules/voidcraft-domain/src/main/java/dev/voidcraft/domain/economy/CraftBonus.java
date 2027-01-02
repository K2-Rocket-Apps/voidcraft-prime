package dev.voidcraft.domain.economy;

import java.nio.charset.StandardCharsets;

/**
 * The bonus a crafted item earns over its ingredients: between 5.0 and 9.0 percent, fixed per item id by a stable
 * hash so two items made the same way (oak and birch planks) still come out at different prices, and the same item
 * gets the same price on every server and every restart.
 */
public final class CraftBonus {

    /** The least bonus, in permille. */
    public static final int MIN_PERMILLE = 50;

    /** The greatest bonus, in permille. */
    public static final int MAX_PERMILLE = 90;

    private CraftBonus() {
    }

    /**
     * @param item an item id
     * @return its bonus in permille, {@value #MIN_PERMILLE} to {@value #MAX_PERMILLE}
     */
    public static int permille(String item) {
        int hash = 0x811c9dc5;
        for (byte b : item.getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xff;
            hash *= 0x01000193;
        }
        return MIN_PERMILLE + Integer.remainderUnsigned(hash, MAX_PERMILLE - MIN_PERMILLE + 1);
    }
}
