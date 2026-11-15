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
public final class TransporterPadBlock extends ComponentClassBlock
        implements net.minecraft.world.level.block.EntityBlock {

    /** Its look, written by the server ({@link TransporterCondition}). */
    public static final net.minecraft.world.level.block.state.properties.EnumProperty<TransporterCondition> CONDITION =
            TransporterCondition.PROPERTY;

    /** How it moves, written by the server ({@link TransporterMotion}). */
    public static final net.minecraft.world.level.block.state.properties.EnumProperty<TransporterMotion> MOTION =
            TransporterMotion.PROPERTY;

    /**
     * @param properties the block's properties
     * @param tooltip its line and key stats
     */
    public TransporterPadBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties, tooltip);
        registerDefaultState(
                stateDefinition.any().setValue(TransporterCondition.PROPERTY, TransporterCondition.OFFLINE)
                        .setValue(MOTION, TransporterMotion.IDLE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(TransporterCondition.PROPERTY, MOTION);
    }

    @Override
    public net.minecraft.world.level.block.entity.BlockEntity newBlockEntity(net.minecraft.core.BlockPos pos,
            BlockState state) {
        return new TransporterEquipmentBlockEntity(pos, state);
    }

    @Override
    public <T extends net.minecraft.world.level.block.entity.BlockEntity>
            net.minecraft.world.level.block.entity.BlockEntityTicker<T> getTicker(net.minecraft.world.level.Level level,
                    BlockState state, net.minecraft.world.level.block.entity.BlockEntityType<T> type) {
        return TransporterEquipmentBlockEntity.tickerFor(level, type);
    }

}
