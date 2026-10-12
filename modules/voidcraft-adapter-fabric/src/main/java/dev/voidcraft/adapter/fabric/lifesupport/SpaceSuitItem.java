package dev.voidcraft.adapter.fabric.lifesupport;

import dev.voidcraft.model.lifesupport.VacuumExposure;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * One piece of the space suit (ADR-0107 D3). The chest piece carries the air tank: its level lives
 * on the stack, so it travels with the suit through inventories, chests and deaths, and a suit
 * taken off half-empty is still half-empty when it goes back on.
 */
public final class SpaceSuitItem extends ArmorItem {

    private static final String AIR_TAG = "voidcraft:air_ticks";

    public SpaceSuitItem(Type type, Properties properties) {
        super(SpaceSuitMaterial.INSTANCE, type, properties);
    }

    /** @return whether this piece carries the air tank */
    public boolean hasTank() {
        return getType() == Type.CHESTPLATE;
    }

    /**
     * @param stack a suit chest piece
     * @return its tank level; a stack that has never recorded one is <b>empty</b>. A new suit is filled
     *     by wearing it in breathable air for fifteen seconds. A review found that "untagged is full"
     *     let two empty suits combined in the crafting grid — whose repair recipe keeps damage and
     *     enchantments and drops every other tag — come out as a full tank.
     */
    public static int tankTicks(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(AIR_TAG)) {
            return 0;
        }
        return Math.max(0, Math.min(VacuumExposure.TANK_CAPACITY_TICKS, tag.getInt(AIR_TAG)));
    }

    /**
     * @param stack a suit chest piece
     * @param ticks its new tank level
     */
    public static void setTankTicks(ItemStack stack, int ticks) {
        stack.getOrCreateTag().putInt(AIR_TAG, ticks);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, level, lines, flag);
        if (hasTank()) {
            int percent = (int) Math.round(100.0 * tankTicks(stack) / VacuumExposure.TANK_CAPACITY_TICKS);
            lines.add(Component.translatable("item.voidcraft.space_suit.air", percent)
                    .withStyle(percent > 20 ? ChatFormatting.AQUA : ChatFormatting.RED));
        }
        lines.add(Component.translatable("item.voidcraft.space_suit.sealed_hint").withStyle(ChatFormatting.GRAY));
    }
}
