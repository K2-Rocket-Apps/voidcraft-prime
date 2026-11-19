package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.gravity.DeckSupport;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.io.PrintStream;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class VsBlockCollisionShapesTest {

    @BeforeAll
    static void bootstrapVanilla() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    @Test
    void nativeSlabsKeepTheirHalfHeightAndNoncollidingBlocksDoNotSupport() {
        var slab = VsBlockCollisionShapes.at(blocks(Blocks.STONE_SLAB.defaultBlockState()), BlockPos.ZERO);
        assertEquals(1, slab.size());
        assertEquals(0.5, slab.get(0).maxY());
        assertTrue(DeckSupport.supports(new ModelPoint(0.5, 0.5, 0.5), new BlockCell(0, 0, 0), slab.get(0)));
        assertTrue(VsBlockCollisionShapes.at(blocks(Blocks.TORCH.defaultBlockState()), BlockPos.ZERO).isEmpty());
        assertTrue(VsBlockCollisionShapes.at(blocks(Blocks.WATER.defaultBlockState()), BlockPos.ZERO).isEmpty());
    }

    @Test
    void nativeStairTreadsDoNotFillTheirOpenUpperHalf() {
        var shapes = VsBlockCollisionShapes.at(blocks(Blocks.STONE_STAIRS.defaultBlockState()
                .setValue(StairBlock.FACING, Direction.NORTH)), BlockPos.ZERO);
        BlockCell cell = new BlockCell(0, 0, 0);
        assertTrue(shapes.stream().anyMatch(shape ->
                DeckSupport.supports(new ModelPoint(0.5, 0.5, 0.9), cell, shape)));
        assertFalse(shapes.stream().filter(shape -> shape.maxY() == 1.0).anyMatch(shape ->
                DeckSupport.supports(new ModelPoint(0.5, 1.0, 0.9), cell, shape)));
    }

    private static BlockGetter blocks(BlockState state) {
        return new BlockGetter() {
            @Override
            public BlockState getBlockState(BlockPos pos) {
                return pos.equals(BlockPos.ZERO) ? state : Blocks.AIR.defaultBlockState();
            }

            @Override
            public BlockEntity getBlockEntity(BlockPos pos) {
                return null;
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                return Fluids.EMPTY.defaultFluidState();
            }

            @Override
            public int getHeight() {
                return 256;
            }

            @Override
            public int getMinBuildHeight() {
                return 0;
            }
        };
    }
}
