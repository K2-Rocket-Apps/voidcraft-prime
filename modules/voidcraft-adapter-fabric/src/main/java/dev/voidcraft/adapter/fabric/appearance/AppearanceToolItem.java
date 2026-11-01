package dev.voidcraft.adapter.fabric.appearance;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The appearance tool: changes how placed blocks look and nothing else.
 *
 * <p>Right-click a block to open its panel (or, with a block in the off hand, to wear that block's look at once);
 * sneak and right-click to give it its own look back; left-click and sneak-left-click mark the two corners of an
 * area; right-click the air to open the panel on the marked area. The tool never breaks a block it is swung at.
 */
public final class AppearanceToolItem extends Item {

    /**
     * @param properties the item's properties
     */
    public AppearanceToolItem(Properties properties) {
        super(properties);
    }

    /**
     * @param player a player
     * @return whether they hold the tool in either hand
     */
    public static boolean holding(Player player) {
        return player.getMainHandItem().getItem() instanceof AppearanceToolItem
                || player.getOffhandItem().getItem() instanceof AppearanceToolItem;
    }

    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        return false;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND) {
            return InteractionResultHolder.pass(stack);
        }
        if (level.isClientSide()) {
            AppearanceRegistrations.clientHooks().openArea();
        }
        return InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("item.voidcraft.appearance_tool.tooltip.use")
                .withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.voidcraft.appearance_tool.tooltip.offhand")
                .withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.voidcraft.appearance_tool.tooltip.restore")
                .withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.voidcraft.appearance_tool.tooltip.corners")
                .withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.voidcraft.appearance_tool.tooltip.visual")
                .withStyle(ChatFormatting.DARK_AQUA));
    }
}
