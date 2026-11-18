package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.collision.CollisionGeometryPort;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** Game-thread-only geometry for the witness tracker. Chunk reads never request loading. */
public final class VsCollisionGeometry implements CollisionGeometryPort {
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
                for (int y = lowY; y <= highY; y++) {
                    if (!chunk.getSection(y - level.getMinSection()).hasOnlyAir()) {
                        result.add(BlockRegion.between(
                                new BlockCell(Math.max(lo.x(), x << 4), Math.max(lo.y(), y << 4),
                                        Math.max(lo.z(), z << 4)),
                                new BlockCell(Math.min(hi.x(), (x << 4) + 15), Math.min(hi.y(), (y << 4) + 15),
                                        Math.min(hi.z(), (z << 4) + 15))));
                    }
                }
            }
        }
        return ShipResult.of(List.copyOf(result));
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
    public long motionGeneration(ShipHandle ship) {
        return ships.collisionMotionGeneration(ship);
    }

    @Override
    public Cell hullCell(ShipHandle ship, BlockCell cell) {
        var dimension = ships.collisionDimension(ship);
        return dimension == null ? UNAVAILABLE : read(ships.levelOf(dimension), cell);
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
