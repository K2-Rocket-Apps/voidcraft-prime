package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.SealCatalog;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Which of Minecraft's own blocks let air past, read from their real shapes and held against the production seal
 * table. A sign, a flower or water standing in a hull hole used to hold the room's air, because the table named sixteen
 * leaky blocks and sealed every other one.
 *
 * <p>The table is keyed by block type alone, so a block leaks only when <em>no</em> state of it can close its cell. A
 * stair, a slab, a door or a trapdoor closes in some states and not in others; those seal until the ship says which
 * state a block is in.
 */
class VanillaFittingSealTest {

    @BeforeAll
    static void vanillaBlocks() {
        VanillaRegistries.bootstrap();
    }

    @Test
    @DisplayName("a vanilla block that never closes its cell leaks, and every other one seals")
    void theTableIsWhatTheShapesSay() {
        SealCatalog seals = ProductionSealCatalog.create();
        Set<String> leaks = new TreeSet<>();
        Set<String> cannotClose = new TreeSet<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            if (!id.getNamespace().equals("minecraft") || block.defaultBlockState().isAir()) {
                continue;
            }
            BlockTypeId type = new BlockTypeId(id.getNamespace(), id.getPath());
            if (seals.classify(new BlockSample(new BlockCell(0, 0, 0), type, true)).equals(CellState.AIR)) {
                leaks.add(id.getPath());
            }
            if (neverCloses(block)) {
                cannotClose.add(id.getPath());
            }
        }
        assertEquals("", minus(cannotClose, leaks), "these seal a hull hole and no state of them closes it");
        assertEquals("", minus(leaks, cannotClose), "these leak and some state of them closes a hull hole");
    }

    /** Whether no state of a block can stand in a one-block hole in a wall, a floor or a ceiling and close it. */
    private static boolean neverCloses(Block block) {
        // Where the shape does not tell: powder snow and honey are drawn as full cubes that entities sink into, and a
        // moving piston holds whatever block is being pushed for two ticks.
        if (block == Blocks.POWDER_SNOW || block == Blocks.HONEY_BLOCK || block == Blocks.MOVING_PISTON) {
            return false;
        }
        // Their collision box is a slab from side to side; what is drawn, and what a player sees through, has gaps.
        if (block instanceof FenceBlock || block instanceof FenceGateBlock || block == Blocks.IRON_BARS
                || block == Blocks.LADDER) {
            return true;
        }
        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            for (Direction.Axis axis : Direction.Axis.values()) {
                if (closesAcross(shape, axis)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether a shape seen along an axis covers the whole cell, so nothing passes it that way. */
    private static boolean closesAcross(VoxelShape shape, Direction.Axis axis) {
        VoxelShape shadow = Shapes.empty();
        for (var box : shape.toAabbs()) {
            shadow = Shapes.or(shadow, switch (axis) {
                case X -> Shapes.create(0, box.minY, box.minZ, 1, box.maxY, box.maxZ);
                case Y -> Shapes.create(box.minX, 0, box.minZ, box.maxX, 1, box.maxZ);
                case Z -> Shapes.create(box.minX, box.minY, 0, box.maxX, box.maxY, 1);
            });
        }
        return !Shapes.joinIsNotEmpty(Shapes.block(), shadow, BooleanOp.ONLY_FIRST);
    }

    @Test
    @DisplayName("panes hold a window's air, as they always did")
    void panesSeal() {
        SealCatalog seals = ProductionSealCatalog.create();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block instanceof StainedGlassPaneBlock || block == Blocks.GLASS_PANE) {
                ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
                assertEquals(CellState.SOLID, seals.classify(new BlockSample(new BlockCell(0, 0, 0),
                        new BlockTypeId(id.getNamespace(), id.getPath()), true)), id.toString());
            }
        }
    }

    private static String minus(Set<String> from, Set<String> what) {
        List<String> left = from.stream().filter(name -> !what.contains(name)).toList();
        return left.isEmpty() ? "" : left.size() + ": " + String.join(" ", left);
    }
}
