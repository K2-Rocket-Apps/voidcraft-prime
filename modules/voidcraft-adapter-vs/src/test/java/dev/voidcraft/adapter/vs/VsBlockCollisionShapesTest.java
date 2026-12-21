package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionGeometryPort.Shape;
import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Barrier;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import dev.voidcraft.model.block.BlockCollisionBox;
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
    void reuseStaticClassificationsAcrossShipAndTerrainPositionsWithoutCachingCellContents() {
        var shapes = new VsCollisionGeometry.StateShapes();
        var full = Blocks.STONE.defaultBlockState();
        var first = shapes.of(full, BlockPos.ZERO);
        assertEquals(Shape.FULL_CELL, first.shape());
        assertSame(first, shapes.of(full, new BlockPos(-28669954, 134, 12290070)));
        assertEquals(Shape.EMPTY, shapes.of(Blocks.AIR.defaultBlockState(), BlockPos.ZERO).shape());
        assertEquals(Shape.EMPTY, shapes.of(Blocks.TORCH.defaultBlockState(), BlockPos.ZERO).shape());
        assertEquals(Shape.PARTIAL, shapes.of(Blocks.STONE_SLAB.defaultBlockState(), BlockPos.ZERO).shape());
        assertEquals(Shape.PARTIAL, shapes.of(Blocks.MOVING_PISTON.defaultBlockState(), BlockPos.ZERO).shape());
        assertEquals(first, shapes.of(full, BlockPos.ZERO));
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
    void fullBlockMaterialReadsShareOnlyTheCanonicalBoxList() {
        var stone = material(Blocks.STONE.defaultBlockState());
        var glass = material(Blocks.GLASS.defaultBlockState());
        assertSame(stone.shape(), glass.shape());
        assertSame(BlockCollisionBox.FULL_CELL, stone.shape().get(0));
        assertTrue(stone.hardness() > glass.hardness());
        assertEquals(0.5, material(Blocks.STONE_SLAB.defaultBlockState()).shape().get(0).maxY());
        assertTrue(material(Blocks.AIR.defaultBlockState()).shape().isEmpty());
    }

    @Test
    void collisionMaterialUsesRealVanillaHardnessAndExcludesEmptyGeometry() {
        var catalog = new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog());
        assertEquals(Sample.EMPTY, material(Blocks.TORCH.defaultBlockState()));
        assertEquals(Sample.EMPTY, material(Blocks.WATER.defaultBlockState()));
        assertEquals(Barrier.RIGID, catalog.resolve(material(Blocks.BEDROCK.defaultBlockState()), false));
        long obsidian = crushWork(catalog, Blocks.OBSIDIAN.defaultBlockState());
        long stone = crushWork(catalog, Blocks.STONE.defaultBlockState());
        long wool = crushWork(catalog, Blocks.WHITE_WOOL.defaultBlockState());
        long glass = crushWork(catalog, Blocks.GLASS.defaultBlockState());
        assertTrue(obsidian > stone && stone > wool && wool > glass && glass > 0);
        assertEquals(1_600_000, crushWork(catalog, Blocks.CHEST.defaultBlockState()));
        assertTrue(material(Blocks.STONE_SLAB.defaultBlockState()).contact());
    }

    private static Sample material(BlockState state) {
        return VsCollisionGeometry.materialOf(state, blocks(state), BlockPos.ZERO);
    }

    private static long crushWork(MechanicalMaterialCatalog catalog, BlockState state) {
        return assertInstanceOf(Deformable.class, catalog.resolve(material(state), false)).profile()
                .crushWork().value();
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
