package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/**
 * The transporter pad (ADR-0152, plan section 5.3): a full cube set flush into the deck, so a passenger standing on it
 * never falls through. It has no facing: its petals are symmetric, and discovery points it up.
 */
public final class TransporterPadBlock extends ComponentClassBlock {

    /**
     * @param properties the block's properties
     * @param tooltip its line and key stats
     */
    public TransporterPadBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties, tooltip);
        registerDefaultState(
                stateDefinition.any().setValue(TransporterCondition.PROPERTY, TransporterCondition.OFFLINE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(TransporterCondition.PROPERTY);
    }
}
