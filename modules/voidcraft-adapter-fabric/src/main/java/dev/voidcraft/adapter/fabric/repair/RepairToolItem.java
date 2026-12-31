package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.adapter.fabric.space.PlacedBlocks;
import dev.voidcraft.model.repair.RepairToolId;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;

/** A reusable physical repair tool; the server owns every gameplay decision after its use. */
public final class RepairToolItem extends Item {

    private final RepairToolId tool;

    public RepairToolItem(RepairToolId tool, Properties properties) {
        super(properties);
        this.tool = Objects.requireNonNull(tool, "tool");
    }

    /** The server-validated tool identity. */
    public RepairToolId tool() {
        return tool;
    }

    /** Resolves a held item to its repair-tool identity without trusting an item id claim. */
    public static Optional<RepairToolId> toolOf(ItemStack stack) {
        return stack.getItem() instanceof RepairToolItem repairTool
                && BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(
                        new ResourceLocation(repairTool.tool.namespace(), repairTool.tool.path()))
                ? Optional.of(repairTool.tool)
                : Optional.empty();
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getLevel().isClientSide) {
            return InteractionResult.SUCCESS;
        }
        Player player = context.getPlayer();
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }
        return RepairInteractionBridge.submit(serverPlayer,
                        PlacedBlocks.at(context.getLevel(), context.getClickedPos()), context.getClickedFace(), tool)
                ? InteractionResult.CONSUME
                : InteractionResult.PASS;
    }
}
