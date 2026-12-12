package dev.voidcraft.adapter.fabric.assembly;

import dev.voidcraft.model.assembly.AssemblySummary;
import dev.voidcraft.model.assembly.AssemblySummaryCodec;
import java.util.List;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** An attended view of a server-owned scan. */
public final class AssemblyMenu extends AbstractContainerMenu {
    private final BlockPos pos;
    private final Level level;
    private AssemblySummary summary;
    private String feedback = "";
    private AssemblyMenu(int id, BlockPos pos, Level level, AssemblySummary summary) {
        super(AssemblyRegistrations.menuType, id);
        this.pos = pos;
        this.level = level;
        this.summary = summary;
    }
    static AssemblySummary scan(String name) {
        return new AssemblySummary(name, 0, 0, 0, 0, false, false, false, false, false, false,
                List.of("Structure scanning is not available yet."));
    }
    static ExtendedScreenHandlerFactory factory(BlockPos pos, AssemblySummary initial) {
        return new ExtendedScreenHandlerFactory() {
            @Override public void writeScreenOpeningData(ServerPlayer player, FriendlyByteBuf buf) {
                buf.writeBlockPos(pos);
                buf.writeByteArray(AssemblySummaryCodec.encode(initial));
            }
            @Override public Component getDisplayName() { return Component.literal("Ship Assembly"); }
            @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
                return new AssemblyMenu(id, pos, player.level(), initial);
            }
        };
    }
    static AssemblyMenu client(int id, Inventory inventory, FriendlyByteBuf buf) {
        return new AssemblyMenu(id, buf.readBlockPos(), inventory.player.level(),
                AssemblySummaryCodec.decode(buf.readByteArray(16384)));
    }
    public BlockPos pos() { return pos; }
    public AssemblySummary summary() { return summary; }
    public String feedback() { return feedback; }
    public void update(AssemblySummary value, String message) { summary = value; feedback = message; }
    @Override public boolean stillValid(Player player) {
        return player.level() == level && player.distanceToSqr(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) <= 64
                && level.hasChunkAt(pos) && level.getBlockState(pos).is(AssemblyRegistrations.SHIP_ASSEMBLY_CORE_BLOCK)
                && level.getBlockEntity(pos) instanceof AssemblyCoreEntity;
    }
    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }
}
