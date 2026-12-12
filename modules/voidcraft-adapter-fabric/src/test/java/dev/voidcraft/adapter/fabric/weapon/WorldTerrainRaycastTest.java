package dev.voidcraft.adapter.fabric.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.WorldBlockImpactPort.Hit;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Uses Minecraft's real height access, voxel traversal and block collision shapes. */
class WorldTerrainRaycastTest {

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void outsideBothDimensionHeightLimitsIsKnownEmptyWithoutChunkOrBlockReads() {
        for (int[] bounds : new int[][] {{-64, 384}, {-384, 1024}}) {
            Terrain terrain = new Terrain(bounds[0], bounds[1]);
            for (double y : new double[] {bounds[0] - 1.5, bounds[0] + bounds[1], 46_528.0}) {
                assertTrue(terrain.hit(new WorldPoint(0.5, y, 0.5), new WorldPoint(20.5, y, 0.5)).isEmpty());
            }
            assertEquals(0, terrain.availabilityReads);
            assertEquals(0, terrain.blockReads);
        }
    }

    @Test
    void crossingTheCeilingDoesNotInventAnUnreadableWall() {
        for (int[] bounds : new int[][] {{-64, 384}, {-384, 1024}}) {
            Terrain terrain = new Terrain(bounds[0], bounds[1]);
            double ceiling = bounds[0] + bounds[1];
            assertTrue(terrain.hit(new WorldPoint(0.5, ceiling - 2, 0.5),
                    new WorldPoint(0.5, ceiling, 0.5)).isEmpty());
            assertTrue(terrain.hit(new WorldPoint(0.5, bounds[0] + 0.5, 0.5),
                    new WorldPoint(0.5, bounds[0] - 2, 0.5)).isEmpty());
        }
    }

    @Test
    void enteringBuildHeightFromEitherSideFindsTheRealWall() {
        for (int[] bounds : new int[][] {{-64, 384}, {-384, 1024}}) {
            Terrain terrain = new Terrain(bounds[0], bounds[1]);
            int ceiling = bounds[0] + bounds[1];
            terrain.blocks.put(new BlockPos(0, ceiling - 1, 0), Blocks.STONE.defaultBlockState());
            Hit down = terrain.hit(new WorldPoint(0.5, ceiling + 2, 0.5),
                    new WorldPoint(0.5, ceiling - 2, 0.5)).orElseThrow();
            assertEquals(ceiling, down.point().y(), 1e-9);
            assertEquals(0.5, down.entry(), 1e-9);
            terrain.blocks.put(new BlockPos(0, bounds[0], 0), Blocks.STONE.defaultBlockState());
            Hit up = terrain.hit(new WorldPoint(0.5, bounds[0] - 2, 0.5),
                    new WorldPoint(0.5, bounds[0] + 2, 0.5)).orElseThrow();
            assertEquals(bounds[0], up.point().y(), 1e-9);
            assertEquals(0.5, up.entry(), 1e-9);
        }
    }

    @Test
    void inHeightMissingColumnStillStopsAtItsActualEntry() {
        Terrain terrain = new Terrain(-64, 384);
        terrain.loaded = pos -> pos.getX() < 16;
        Hit hit = terrain.hit(new WorldPoint(14, 0.5, 0.5), new WorldPoint(18, 0.5, 0.5)).orElseThrow();
        assertTrue(hit.blockType().isEmpty());
        assertEquals(16, hit.point().x(), 1e-9);
        assertEquals(0.5, hit.entry(), 1e-9);
        assertFalse(hit.breakable());
    }

    @Test
    void unreadableEndpointIsAtOneNotAtTheMuzzle() {
        Terrain terrain = new Terrain(-64, 384);
        terrain.loaded = pos -> pos.getX() < 16;
        Hit hit = terrain.hit(new WorldPoint(14, 0.5, 0.5), new WorldPoint(16, 0.5, 0.5)).orElseThrow();
        assertEquals(1.0, hit.entry(), 1e-9);
        assertEquals(16.0, hit.point().x(), 1e-9);
        assertTrue(hit.entry() > 0.75, "a ship/field at t=0.75 must remain the nearer contact");
    }

    @Test
    void unreadableStartInsideIsZeroButLeavingItsFaceDoesNotHitBehindTheShot() {
        Terrain terrain = new Terrain(-64, 384);
        terrain.loaded = pos -> pos.getX() < 16;
        Hit inside = terrain.hit(new WorldPoint(16.5, 0.5, 0.5), new WorldPoint(18, 0.5, 0.5)).orElseThrow();
        assertEquals(0.0, inside.entry());
        assertEquals(16.5, inside.point().x());
        Hit entering = terrain.hit(new WorldPoint(16, 0.5, 0.5), new WorldPoint(18, 0.5, 0.5)).orElseThrow();
        assertEquals(0.0, entering.entry());
        assertTrue(terrain.hit(new WorldPoint(16, 0.5, 0.5), new WorldPoint(14, 0.5, 0.5)).isEmpty());
    }

    @Test
    void realPartialShapesAndUnbreakableWallsKeepTheirCollisionSemantics() {
        Terrain terrain = new Terrain(-64, 384);
        terrain.blocks.put(new BlockPos(2, 0, 0), Blocks.STONE_SLAB.defaultBlockState());
        assertTrue(terrain.hit(new WorldPoint(0.5, 0.75, 0.5), new WorldPoint(4, 0.75, 0.5)).isEmpty());
        Hit slab = terrain.hit(new WorldPoint(0.5, 0.25, 0.5), new WorldPoint(4, 0.25, 0.5)).orElseThrow();
        assertEquals(2.0, slab.point().x(), 1e-9);
        assertTrue(slab.breakable());
        terrain.blocks.put(new BlockPos(3, 0, 0), Blocks.BEDROCK.defaultBlockState());
        Hit bedrock = terrain.hit(new WorldPoint(0.5, 0.75, 0.5), new WorldPoint(4, 0.75, 0.5)).orElseThrow();
        assertEquals(3.0, bedrock.point().x(), 1e-9);
        assertFalse(bedrock.breakable());
    }

    private static final class Terrain implements BlockGetter {
        private final int min;
        private final int height;
        private final Map<BlockPos, BlockState> blocks = new HashMap<>();
        private Predicate<BlockPos> loaded = pos -> true;
        private int availabilityReads;
        private int blockReads;

        private Terrain(int min, int height) {
            this.min = min;
            this.height = height;
        }

        private Optional<Hit> hit(WorldPoint from, WorldPoint to) {
            return WorldTerrainRaycast.firstHit(this, pos -> {
                assertFalse(isOutsideBuildHeight(pos), "outside height is not a chunk query");
                availabilityReads++;
                return loaded.test(pos);
            }, from, to);
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            assertFalse(isOutsideBuildHeight(pos), "do not read out-of-height terrain");
            assertTrue(loaded.test(pos), "do not read an unavailable chunk");
            blockReads++;
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public int getHeight() {
            return height;
        }

        @Override
        public int getMinBuildHeight() {
            return min;
        }
    }
}
