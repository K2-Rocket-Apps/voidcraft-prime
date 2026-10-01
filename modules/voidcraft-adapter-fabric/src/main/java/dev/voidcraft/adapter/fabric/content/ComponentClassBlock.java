package dev.voidcraft.adapter.fabric.content;

import java.util.List;
import java.util.Objects;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

/**
 * A plain, unoriented block of one component class (Issue #271): a reactor core, storage block,
 * shield emitter, magazine, life-support unit or electronic-warfare emitter, carrying the class line
 * and key stats its item tooltip shows. Behaviourally it is exactly a {@link Block}; the class
 * itself is authored by discovery from the block's id, never from this object.
 */
public final class ComponentClassBlock extends Block {

    private final ComponentClassTooltip tooltip;

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     */
    public ComponentClassBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties);
        this.tooltip = Objects.requireNonNull(tooltip, "tooltip");
    }

    /** @return the class line and key stats this block's item shows */
    public ComponentClassTooltip componentClass() {
        return tooltip;
    }

    @Override
    public void appendHoverText(
            ItemStack stack, @Nullable BlockGetter level, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, level, lines, flag);
        tooltip.appendTo(lines);
    }
}
