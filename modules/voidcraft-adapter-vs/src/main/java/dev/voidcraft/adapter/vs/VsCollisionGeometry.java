package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.collision.CollisionGeometryPort;
import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntBinaryOperator;
import java.util.function.IntPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** Game-thread-only geometry for the witness tracker. Chunk reads never request loading. */
public final class VsCollisionGeometry implements CollisionGeometryPort, CollisionMaterialPort {
    private static final Cell EMPTY = new Cell(Shape.EMPTY, 0);
    private static final Cell UNAVAILABLE = new Cell(Shape.UNAVAILABLE, 0);
    private static final ResourceLocation BREACH_FIELD = new ResourceLocation("voidcraft", "breach_field");
    private final VsShipAdapter ships;

    public VsCollisionGeometry(VsShipAdapter ships) {
        this.ships = ships;
    }

    @Override
    public ShipResult<List<BlockRegion>> terrainSections(DimensionKey dimension, BlockRegion query, int limit) {
        ServerLevel level = ships.levelOf(dimension);
        if (level == null) {
            return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
        }
        BlockCell lo = query.min();
        BlockCell hi = query.max();
        int lowY = Math.max(lo.y() >> 4, level.getMinSection());
        int highY = Math.min(hi.y() >> 4, level.getMaxSection() - 1);
        if (highY < lowY) {
            return ShipResult.of(List.of());
        }
        long nx = (long) (hi.x() >> 4) - (lo.x() >> 4) + 1;
        long nz = (long) (hi.z() >> 4) - (lo.z() >> 4) + 1;
        if (nx > limit || nz > limit || nx * nz * (highY - lowY + 1) > limit) {
            return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
        }
        var result = new ArrayList<BlockRegion>();
        for (int x = lo.x() >> 4; x <= hi.x() >> 4; x++) {
            for (int z = lo.z() >> 4; z <= hi.z() >> 4; z++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null || ValkyrienSkies.api().isChunkInShipyard(level, x, z)) {
                    return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
                }
                int minX = Math.max(lo.x(), x << 4);
                int maxX = Math.min(hi.x(), (x << 4) + 15);
                int minZ = Math.max(lo.z(), z << 4);
                int maxZ = Math.min(hi.z(), (z << 4) + 15);
                LevelChunk column = chunk;
                int minSection = level.getMinSection();
                columnRegions(minX, maxX, minZ, maxZ, lowY, highY, lo.y(), hi.y(),
                        y -> !column.getSection(y - minSection).hasOnlyAir(),
                        (cx, cz) -> column.getHeight(Heightmap.Types.WORLD_SURFACE, cx & 15, cz & 15), result);
            }
        }
        return ShipResult.of(List.copyOf(result));
    }

    /**
     * One chunk column's share of {@link #terrainSections}: each of its sections from {@code lowY} to {@code highY}
     * that holds a block, clipped to the query's {@code loY} to {@code hiY} and below the column's highest block. Above
     * that there is only air: clipping to it lets a hull over flat ground read the ground, not the sixteen-tall section
     * of air it is in (the live Strake drop of Issue #651 spent 57,000 cells a step on that air). The heightmap is read
     * only when a section holds a block, so a column of open space costs a look at each of its sections, not 256 reads
     * of its heightmap, every physics step.
     *
     * @param sectionHasBlocks whether a section, by its index, holds anything but air
     * @param height the highest non-air cell's y at a column cell
     * @param out where its regions are added, lowest first
     */
    static void columnRegions(int minX, int maxX, int minZ, int maxZ, int lowY, int highY, int loY, int hiY,
            IntPredicate sectionHasBlocks, IntBinaryOperator height, List<BlockRegion> out) {
        int first = lowY;
        while (first <= highY && !sectionHasBlocks.test(first)) {
            first++;
        }
        if (first > highY) {
            return;
        }
        int top = Integer.MIN_VALUE;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                top = Math.max(top, height.applyAsInt(cx, cz));
            }
        }
        for (int y = first; y <= highY; y++) {
            int minY = Math.max(loY, y << 4);
            int maxY = Math.min(Math.min(hiY, (y << 4) + 15), top);
            if (minY <= maxY && sectionHasBlocks.test(y)) {
                out.add(BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)));
            }
        }
    }

    @Override
    public Cell terrainCell(DimensionKey dimension, BlockCell cell) {
        ServerLevel level = ships.levelOf(dimension);
        if (level == null || ValkyrienSkies.api().isChunkInShipyard(level, cell.x() >> 4, cell.z() >> 4)) {
            return UNAVAILABLE;
        }
        return read(level, cell);
    }

    @Override
    public int terrainColumnTop(DimensionKey dimension, int x, int z) {
        ServerLevel level = ships.levelOf(dimension);
        if (level == null || ValkyrienSkies.api().isChunkInShipyard(level, x >> 4, z >> 4)) {
            return Integer.MAX_VALUE;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        // The heightmap a chunk keeps as its blocks change: above it there is only air.
        return chunk == null ? Integer.MAX_VALUE : chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
    }

    @Override
    public void terrainColumnTops(DimensionKey dimension, BlockRegion columns, int[] tops) {
        ServerLevel level = ships.levelOf(dimension);
        if (level == null) {
            Arrays.fill(tops, 0, columnCount(columns), Integer.MAX_VALUE);
            return;
        }
        fillColumnTops(columns, (chunkX, chunkZ) -> {
            if (ValkyrienSkies.api().isChunkInShipyard(level, chunkX, chunkZ)) {
                return null;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
            return chunk == null ? null : (x, z) -> chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        }, tops);
    }

    /** A chunk's column heights, by the column's place in its chunk. */
    interface ColumnHeights {
        int top(int localX, int localZ);
    }

    /** A loaded world chunk's heights, or {@code null} for a chunk that is not loaded or is in the shipyard. */
    interface ChunkHeights {
        ColumnHeights at(int chunkX, int chunkZ);
    }

    /**
     * {@link #terrainColumnTop} for each column of an area, asking for each chunk it spans once.
     *
     * @param tops filled as {@link dev.voidcraft.domain.collision.CollisionGeometryPort#terrainColumnTops} says
     */
    static void fillColumnTops(BlockRegion columns, ChunkHeights chunks, int[] tops) {
        int minX = columns.min().x();
        int minZ = columns.min().z();
        int maxX = columns.max().x();
        int maxZ = columns.max().z();
        int width = maxZ - minZ + 1;
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                ColumnHeights heights = chunks.at(chunkX, chunkZ);
                int x0 = Math.max(minX, chunkX << 4);
                int x1 = Math.min(maxX, (chunkX << 4) + 15);
                int z0 = Math.max(minZ, chunkZ << 4);
                int z1 = Math.min(maxZ, (chunkZ << 4) + 15);
                for (int x = x0; x <= x1; x++) {
                    for (int z = z0; z <= z1; z++) {
                        tops[(x - minX) * width + z - minZ] = heights == null ? Integer.MAX_VALUE
                                : heights.top(x & 15, z & 15);
                    }
                }
            }
        }
    }

    private static int columnCount(BlockRegion columns) {
        return (columns.max().x() - columns.min().x() + 1) * (columns.max().z() - columns.min().z() + 1);
    }

    @Override
    public long motionGeneration(ShipHandle ship) {
        return ships.collisionMotionGeneration(ship);
    }

    @Override
    public Cell hullCell(ShipHandle ship, BlockCell cell) {
        var dimension = ships.collisionDimension(ship);
        return dimension == null ? UNAVAILABLE : read(ships.levelOf(dimension), cell);
    }

    @Override
    public ShipResult<Sample> hullMaterial(ShipHandle ship, BlockCell cell) {
        DimensionKey dimension = ships.collisionDimension(ship);
        ServerLevel level = dimension == null ? null : ships.levelOf(dimension);
        BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
        if (level == null || !ships.ownsCollisionCell(ship, level, pos)) {
            return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
        }
        return readMaterial(level, pos);
    }

    @Override
    public ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell) {
        ServerLevel level = ships.levelOf(dimension);
        if (level == null || ValkyrienSkies.api().isChunkInShipyard(level, cell.x() >> 4, cell.z() >> 4)) {
            return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
        }
        return readMaterial(level, new BlockPos(cell.x(), cell.y(), cell.z()));
    }

    private static ShipResult<Sample> readMaterial(ServerLevel level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos.getY())) {
            return ShipResult.of(Sample.EMPTY);
        }
        var blocks = new MaterialNeighborhood(level, pos);
        try {
            return ShipResult.of(materialOf(blocks.getBlockState(pos), blocks, pos));
        } catch (UnresolvedMaterialShape unresolved) {
            return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
        }
    }

    static Sample materialOf(BlockState state, BlockGetter blocks, BlockPos pos) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (state.isAir() || id.equals(BREACH_FIELD)) {
            return Sample.EMPTY;
        }
        List<BlockCollisionBox> shape = new ArrayList<>();
        state.getCollisionShape(blocks, pos).forAllBoxes((minX, minY, minZ, maxX, maxY, maxZ) -> {
            if (shape.size() == Sample.MAX_SHAPE_BOXES) {
                throw new UnresolvedMaterialShape();
            }
            shape.add(new BlockCollisionBox(minX, minY, minZ, maxX, maxY, maxZ));
        });
        if (shape.isEmpty()) {
            return Sample.EMPTY;
        }
        return new Sample(new BlockTypeId(id.getNamespace(), id.getPath()), true,
                state.getDestroySpeed(blocks, pos), state.getBlock().getExplosionResistance(), shape);
    }

    /** Some native and modded shapes read their neighbors. Restrict that context to nearby resident blocks. */
    private record MaterialNeighborhood(ServerLevel level, BlockPos centre) implements BlockGetter {
        @Override
        public BlockState getBlockState(BlockPos pos) {
            LevelChunk chunk = residentChunk(pos);
            return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos);
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            LevelChunk chunk = residentChunk(pos);
            return chunk == null ? null : chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return level.getHeight();
        }

        @Override
        public int getMinBuildHeight() {
            return level.getMinBuildHeight();
        }

        private LevelChunk residentChunk(BlockPos pos) {
            if (Math.abs((long) pos.getX() - centre.getX()) > 1
                    || Math.abs((long) pos.getY() - centre.getY()) > 1
                    || Math.abs((long) pos.getZ() - centre.getZ()) > 1) {
                throw new UnresolvedMaterialShape();
            }
            if (level.isOutsideBuildHeight(pos.getY())) {
                return null;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) {
                throw new UnresolvedMaterialShape();
            }
            return chunk;
        }
    }

    private static final class UnresolvedMaterialShape extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static Cell read(ServerLevel level, BlockCell cell) {
        if (level == null) {
            return UNAVAILABLE;
        }
        if (level.isOutsideBuildHeight(cell.y())) {
            return EMPTY;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(cell.x() >> 4, cell.z() >> 4);
        if (chunk == null) {
            return UNAVAILABLE;
        }
        var pos = new BlockPos(cell.x(), cell.y(), cell.z());
        BlockState state = chunk.getBlockState(pos);
        if (state.isAir() || BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(BREACH_FIELD)) {
            return EMPTY;
        }
        int id = Block.getId(state);
        if (state.getBlock().hasDynamicShape()) {
            return new Cell(Shape.PARTIAL, id);
        }
        var shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, pos);
        if (shape.isEmpty()) {
            return EMPTY;
        }
        return new Cell(Block.isShapeFullBlock(shape) ? Shape.FULL_CELL : Shape.PARTIAL, id);
    }
}
