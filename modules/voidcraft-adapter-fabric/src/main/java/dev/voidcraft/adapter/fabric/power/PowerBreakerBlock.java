package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.adapter.fabric.content.MachineryConditionProperty;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * The one power block whose blockstate is not fixed at placement.
 *
 * <p>{@link #OPEN} is a presentation projection of the breaker component's own
 * {@code PowerLinkExtension.closed()}, never a second source of truth — nothing here decides
 * whether the network is actually open, and right-clicking or breaking this block cannot change
 * it. {@link PowerBreakerBlockEntity#serverTick} is the one writer, and it writes only what
 * {@link PowerBlockStatusSource#breakerClosed} last reported committed. The default state is
 * closed, matching {@code PowerDiscoveryRules}: a freshly placed breaker does not silently cut a
 * live network in half.
 */
public final class PowerBreakerBlock extends BaseEntityBlock {

    /** Whether this breaker is presented open (not conducting). Default false: closed. */
    public static final BooleanProperty OPEN = BooleanProperty.create("open");

    public PowerBreakerBlock(Properties properties) {
        super(properties);
        registerDefaultState(getStateDefinition().any().setValue(OPEN, false)
                .setValue(MachineryConditionProperty.CONDITION, MachineryConditionProperty.Value.OFFLINE));
    }

    @Override
    protected void createBlockStateDefinition(
            StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        builder.add(OPEN, MachineryConditionProperty.CONDITION);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    @Override
    public int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        return level.getMaxLightLevel();
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PowerBreakerBlockEntity(PowerRegistrations.breakerBlockEntityType(), pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (levelIn, pos, stateIn, entity) -> ((PowerBreakerBlockEntity) entity).serverTick(levelIn, pos);
    }
}
