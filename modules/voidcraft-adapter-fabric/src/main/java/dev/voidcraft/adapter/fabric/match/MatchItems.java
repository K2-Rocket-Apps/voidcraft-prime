package dev.voidcraft.adapter.fabric.match;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Match items (Issue #316, ADR-0143 D4): the kit a participant is issued is marked as the match's own, and never leaves
 * the match. It cannot be dropped, thrown or spilled on death, and it is taken back at the match's end with everything
 * else the participant holds, when their own inventory is given back.
 */
public final class MatchItems {

    /** The item tag every kit stack carries. */
    public static final String TAG = "VoidcraftMatchItem";

    /** What happens to a stack a player is about to drop. */
    enum Verdict {
        /** Not a match item: it drops as it always did. */
        DROP,
        /** A living player's match item: it goes back into their inventory. */
        KEEP,
        /** A dead player's match item: it is gone, and their next respawn in the match issues the kit again. */
        DESTROY
    }

    private MatchItems() {
    }

    /**
     * @param stack a stack
     * @return whether it is a match item
     */
    public static boolean isMatchItem(ItemStack stack) {
        return !stack.isEmpty() && stack.hasTag() && stack.getTag().getBoolean(TAG);
    }

    /**
     * Marks a stack as a match item.
     *
     * @param stack the stack
     * @return the same stack
     */
    public static ItemStack mark(ItemStack stack) {
        stack.getOrCreateTag().putBoolean(TAG, true);
        return stack;
    }

    static Verdict verdict(boolean matchItem, boolean alive) {
        if (!matchItem) {
            return Verdict.DROP;
        }
        return alive ? Verdict.KEEP : Verdict.DESTROY;
    }

    /**
     * The drop mixin's question.
     *
     * @param player who drops it
     * @param stack what they drop
     * @return true when the drop is refused: the stack is back in their inventory, or gone with their death
     */
    public static boolean refuseDrop(Player player, ItemStack stack) {
        if (player.level().isClientSide()) {
            return false;
        }
        Verdict verdict = verdict(isMatchItem(stack), player.isAlive() && !player.isDeadOrDying());
        if (verdict == Verdict.KEEP && !player.getInventory().add(stack)) {
            // It came out of this inventory a moment ago; if it no longer fits it is gone rather than dropped.
            stack.setCount(0);
        }
        return verdict != Verdict.DROP;
    }
}
