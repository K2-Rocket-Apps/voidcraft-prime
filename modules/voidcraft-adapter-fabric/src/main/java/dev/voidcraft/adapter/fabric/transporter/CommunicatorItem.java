package dev.voidcraft.adapter.fabric.transporter;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.core.registries.BuiltInRegistries;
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
 * The communicator (ADR-0152 Amendments 8 and 15, plan sections 5.10 and 9): right-click a transporter core of your ship
 * to pair it. Used, it opens its overlay (plan section 9.4): the paired ship, a status line, RECALL, DISTRESS, CANCEL,
 * the consent toggles and UNPAIR, each a {@code /transporter communicator} request the server decides. Its cell is its
 * durability, {@value #CELL} recalls' worth: the holder's own recall and a distress call spend one, and an operator's
 * beam-up or extraction needs it carried and charged. It recharges in a ship's armory rack, or at once with a sneak
 * right-click on a powered Transporter console. What the item carries is only a sealed copy of its pairing, for its
 * tooltip; the server's registry decides every request.
 */
public final class CommunicatorItem extends Item {

    /** The tag holding the item's copy of its pairing. */
    public static final String TAG = "VoidcraftCommunicator";
    /** Its cell, in recalls (plan section 5.10). */
    public static final int CELL = 20;
    /** Ticks of an armory rack's service per recall recharged. */
    public static final int RACK_TICKS_PER_CHARGE = 20;

    private static volatile Consumer<InteractionHand> overlay;

    /** @param properties the item's properties; its durability is set to the cell here */
    public CommunicatorItem(Properties properties) {
        super(properties.durability(CELL));
    }

    /**
     * Installs what opens the overlay on the client.
     *
     * @param opener opens the communicator's overlay for the hand it is held in
     */
    public static void installOverlay(Consumer<InteractionHand> opener) {
        overlay = Objects.requireNonNull(opener, "opener");
    }

    /**
     * @param stack a communicator
     * @return how many recalls its cell holds
     */
    public static int charges(ItemStack stack) {
        return Math.max(0, CELL - stack.getDamageValue());
    }

    /**
     * Spends one recall from the cell.
     *
     * @param stack a communicator
     * @return whether it held one
     */
    public static boolean spend(ItemStack stack) {
        if (charges(stack) <= 0) {
            return false;
        }
        stack.setDamageValue(stack.getDamageValue() + 1);
        return true;
    }

    /**
     * Restores recalls to the cell.
     *
     * @param stack a communicator
     * @param recalls how many
     */
    public static void recharge(ItemStack stack, int recalls) {
        stack.setDamageValue(Math.max(0, stack.getDamageValue() - recalls));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        var block = context.getLevel().getBlockState(context.getClickedPos()).getBlock();
        boolean core = TransporterIds.isCore(block);
        boolean console = new net.minecraft.resources.ResourceLocation("voidcraft", "transporter_console")
                .equals(BuiltInRegistries.BLOCK.getKey(block));
        if (!core && !console) {
            return InteractionResult.PASS;
        }
        if (context.getLevel() instanceof ServerLevel level && context.getPlayer() instanceof ServerPlayer player) {
            Optional<TransporterCommunicators.Source> source = TransporterCommunicators.source();
            player.displayClientMessage(source.map(server -> (core
                    ? server.pair(player, context.getItemInHand(), level, context.getClickedPos())
                    : server.recharge(player, context.getItemInHand(), level, context.getClickedPos())).component())
                    .orElse(Component.translatable("voidcraft.transporter.communicator.unavailable")), true);
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            Consumer<InteractionHand> opener = overlay;
            if (opener != null) {
                opener.accept(hand);
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    /** Its cell is refilled by ship power, never by an enchantment such as Mending. */
    @Override
    public boolean isEnchantable(ItemStack stack) {
        return false;
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return stack.getTagElement(TAG) != null;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> lines, TooltipFlag flag) {
        CompoundTag tag = stack.getTagElement(TAG);
        if (tag == null) {
            lines.add(Component.translatable("tooltip.voidcraft.communicator.unpaired"));
        } else {
            lines.add(Component.translatable("tooltip.voidcraft.communicator.paired", tag.getLong("home")));
        }
        lines.add(Component.translatable("tooltip.voidcraft.communicator.cell", charges(stack), CELL));
        lines.add(Component.translatable("tooltip.voidcraft.communicator.use"));
    }
}
