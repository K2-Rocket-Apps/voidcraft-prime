package dev.voidcraft.adapter.vs;

import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;

/**
 * Notices a successful assembler use by a real player, so ownership can be granted only for the engine id that use
 * created. A null player, a thrown use, and a use that creates any number of ships other than one grant nothing.
 */
public final class AssemblerAttribution {

    /** What the composition root does with one assembler use. */
    public interface Watch {
        /** @return the engine ids loaded right now */
        Set<Long> engineIds();

        /**
         * @param before the ids before the use returned
         * @param after the ids after it returned
         * @param player the player on the call
         */
        void assembled(Set<Long> before, Set<Long> after, UUID player);
    }

    private static volatile Watch watch;
    private static final ThreadLocal<Set<Long>> BEFORE = new ThreadLocal<>();
    private static boolean hooked;

    private AssemblerAttribution() {
    }

    /** @param installed the watch, or null when the server stops */
    public static void install(Watch installed) {
        watch = installed;
        BEFORE.remove();
        // ShipAssemblerItem creates the ship before it calls Item.useOn, so a snapshot taken at the head of
        // Item.useOn already contains the new id and the diff is empty. The interaction callback runs first.
        if (installed != null && !hooked) {
            hooked = true;
            UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
                begin(player, player.getItemInHand(hand).getItem());
                return InteractionResult.PASS;
            });
        }
    }

    /**
     * @param player the user, if any
     * @param item the item
     */
    public static void begin(Player player, Item item) {
        Watch current = watch;
        if (current == null || !(player instanceof ServerPlayer) || !assembler(item)) {
            BEFORE.remove();
            return;
        }
        BEFORE.set(current.engineIds());
    }

    /**
     * @param player the user, if any
     * @param item the item
     */
    public static void end(Player player, Item item) {
        Set<Long> prior = BEFORE.get();
        BEFORE.remove();
        Watch current = watch;
        if (prior == null || current == null || !(player instanceof ServerPlayer) || !assembler(item)) {
            return;
        }
        current.assembled(prior, current.engineIds(), player.getUUID());
    }

    private static boolean assembler(Item item) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        return "valkyrienskies".equals(id.getNamespace()) && "ship_assembler".equals(id.getPath());
    }
}
