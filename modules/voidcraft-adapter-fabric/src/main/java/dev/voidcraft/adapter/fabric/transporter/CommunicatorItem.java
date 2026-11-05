package dev.voidcraft.adapter.fabric.transporter;

import java.util.List;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * The communicator (ADR-0152 Amendment 8, plan section 9): right-click a transporter core of your ship to pair it, then
 * use it anywhere to be beamed home, or with sneak held to call distress. What the item carries is only a sealed copy
 * of its pairing, for its tooltip; the server's registry decides every request.
 */
public final class CommunicatorItem extends Item {

    /** The tag holding the item's copy of its pairing. */
    public static final String TAG = "VoidcraftCommunicator";

    /** @param properties the item's properties */
    public CommunicatorItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!TransporterIds.isCore(context.getLevel().getBlockState(context.getClickedPos()).getBlock())) {
            return InteractionResult.PASS;
        }
        if (context.getLevel() instanceof ServerLevel level && context.getPlayer() instanceof ServerPlayer player) {
            Optional<TransporterCommunicators.Source> source = TransporterCommunicators.source();
            player.displayClientMessage(source.map(server -> server.pair(player, context.getItemInHand(), level,
                    context.getClickedPos()).component()).orElse(Component.translatable(
                            "voidcraft.transporter.communicator.unavailable")), true);
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer server) {
            Optional<TransporterCommunicators.Source> source = TransporterCommunicators.source();
            server.displayClientMessage(source.map(found -> found.use(server, stack, player.isShiftKeyDown())
                    .component())
                    .orElse(Component.translatable("voidcraft.transporter.communicator.unavailable")), true);
            player.getCooldowns().addCooldown(this, 20);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> lines, TooltipFlag flag) {
        CompoundTag tag = stack.getTagElement(TAG);
        if (tag == null) {
            lines.add(Component.translatable("tooltip.voidcraft.communicator.unpaired"));
        } else {
            lines.add(Component.translatable("tooltip.voidcraft.communicator.paired", tag.getLong("home")));
        }
        lines.add(Component.translatable("tooltip.voidcraft.communicator.use"));
    }
}
