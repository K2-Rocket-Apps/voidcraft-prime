package dev.voidcraft.model.economy;

/** Where an item's server price came from. */
public enum PriceSource {
    /** The hand-set table of raw goods. */
    HAND,
    /** Its cheapest recipe plus the crafting bonus. */
    RECIPE,
    /** 90 percent of what it turns into (an ore block that smelts into an ingot). */
    SALVAGE,
    /** No hand price and no recipe either way: the floor price. */
    FLOOR,
    /** The server never buys it (creative-only items, spawn eggs). */
    EXCLUDED
}
