package dev.voidcraft.adapter.fabric.assembly;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

/** Placed on a solid face of the candidate build. */
public final class AssemblyCoreBlock extends Block implements EntityBlock {
    public static final IntegerProperty STATUS = IntegerProperty.create("status", 0, 4);
    public AssemblyCoreBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(STATUS, 0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(STATUS);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos against = context.getClickedPos().relative(context.getClickedFace().getOpposite());
        return context.getLevel().getBlockState(against).isFaceSturdy(context.getLevel(), against,
                context.getClickedFace()) ? defaultBlockState() : null;
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new AssemblyCoreEntity(pos, state);
    }
    @Override @SuppressWarnings("deprecation")
    public void tick(BlockState state, net.minecraft.server.level.ServerLevel level, BlockPos pos,
            net.minecraft.util.RandomSource random) {
        if (state.getValue(STATUS) == 1 && level.getBlockEntity(pos) instanceof AssemblyCoreEntity core) {
            level.setBlock(pos, state.setValue(STATUS, core.summary().status()), 3);
        }
    }
    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override @SuppressWarnings("deprecation")
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (player instanceof ServerPlayer serverPlayer && !player.isSpectator()) {
            if (level.getBlockEntity(pos) instanceof AssemblyCoreEntity core) {
                serverPlayer.openMenu(AssemblyMenu.factory(pos.immutable(), core.summary()));
            }
        }
        return InteractionResult.CONSUME;
    }
}
