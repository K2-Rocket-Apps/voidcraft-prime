package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.transporter.CommunicatorItem;
import dev.voidcraft.domain.transporter.CommunicatorCells;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * Whether a paired crew member carries their communicator, and whether its cell holds a charge (plan section 5.10),
 * read from the server's own copy of their inventory: the communicator whose sealed copy names that pairing.
 */
public final class FabricCommunicatorCells implements CommunicatorCells {

    private final MinecraftServer server;

    /** @param server the running server */
    public FabricCommunicatorCells(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public Cell cellOf(UUID holder, long communicator) {
        ServerPlayer player = server.getPlayerList().getPlayer(holder);
        if (player == null) {
            return Cell.NOT_CARRIED;
        }
        boolean empty = false;
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!(stack.getItem() instanceof CommunicatorItem)) {
                continue;
            }
            CompoundTag tag = stack.getTagElement(CommunicatorItem.TAG);
            if (tag == null || tag.getLong("id") != communicator) {
                continue;
            }
            if (CommunicatorItem.charges(stack) > 0) {
                return Cell.CHARGED;
            }
            empty = true;
        }
        return empty ? Cell.EMPTY : Cell.NOT_CARRIED;
    }
}
