package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import java.util.List;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * A replaceable energy cell for one phaser family (ADR-0149): the pistol's cell or the rifle's power pack. Its charge
 * is its own; it is refilled only by a powered armory rack, and moved into a weapon only by the server.
 */
public final class EnergyCellItem extends Item {

    private final PersonalWeaponFamily family;

    /**
     * @param family the family it fits
     * @param properties item properties
     */
    public EnergyCellItem(PersonalWeaponFamily family, Properties properties) {
        super(properties);
        this.family = Objects.requireNonNull(family, "family");
    }

    /** @return the family it fits */
    public PersonalWeaponFamily family() {
        return family;
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return true;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        PersonalWeaponTuning tuning = PersonalWeaponTuning.forFamily(family);
        double share = (double) PersonalWeaponStacks.cellCharge(stack, tuning) / tuning.cellCapacityMilli();
        return Mth.clamp((int) Math.round(13.0 * share), 0, 13);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return 0x4FD8FF;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> lines, TooltipFlag flag) {
        PersonalWeaponTuning tuning = PersonalWeaponTuning.forFamily(family);
        lines.add(Component.translatable("voidcraft.phaser.tooltip.cell",
                PersonalWeaponStacks.cellCharge(stack, tuning) / PersonalWeaponTuning.MILLI, tuning.cellCapacityEu())
                .withStyle(ChatFormatting.GRAY));
    }
}
