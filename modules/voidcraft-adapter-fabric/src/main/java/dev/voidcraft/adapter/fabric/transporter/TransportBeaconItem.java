package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.model.transporter.BeaconRatings;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * The transport beacon's item (plan section 5.9): it carries the beacon's cell, so a world beacon that ran dry stays
 * dry when picked up and placed again (the owner's decision: only a beacon on a ship recharges). A fresh one is full.
 */
public final class TransportBeaconItem extends BlockItem {

    /** The tag the cell is kept under, milli watt-ticks. */
    static final String CELL_TAG = "VoidcraftBeaconCell";

    /**
     * @param block the beacon block
     * @param properties the item's properties
     */
    public TransportBeaconItem(Block block, Properties properties) {
        super(block, properties);
    }

    /**
     * @param stack a beacon item
     * @return its cell: full when it carries none
     */
    public static long cellOf(ItemStack stack) {
        return stack.hasTag() && stack.getTag().contains(CELL_TAG)
                ? BeaconRatings.clamp(stack.getTag().getLong(CELL_TAG)) : BeaconRatings.CELL_MILLI;
    }

    /**
     * @param stack a beacon item
     * @param milli the cell it carries
     */
    public static void setCell(ItemStack stack, long milli) {
        stack.getOrCreateTag().putLong(CELL_TAG, BeaconRatings.clamp(milli));
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, level, lines, flag);
        lines.add(Component.translatable("tooltip.voidcraft.transport_beacon.role"));
        lines.add(Component.translatable("tooltip.voidcraft.transport_beacon.cell",
                BeaconRatings.permille(cellOf(stack)) / 10));
    }
}
