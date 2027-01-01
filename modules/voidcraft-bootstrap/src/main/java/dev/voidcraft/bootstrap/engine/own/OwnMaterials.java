package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;

/** The material of a host block can only come from resident terrain in that dimension. */
final class OwnMaterials implements CollisionMaterialPort {
    private static final ResourceLocation BREACH_FIELD = new ResourceLocation("voidcraft", "breach_field");
    private final MinecraftServer server;
    private final StoredFleet fleet;

    OwnMaterials(MinecraftServer server, StoredFleet fleet) {
        this.server = server;
        this.fleet = fleet;
    }

    @Override
    public ShipResult<Sample> hullMaterial(ShipHandle ship, BlockCell cell) {
        return ShipResult.unavailable(fleet.byKey(ship.ship()).isPresent()
                ? FaultCode.SHIP_NOT_LOADED : FaultCode.SHIP_UNKNOWN);
    }

    @Override
    public ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell) {
        var id = new ResourceLocation(dimension.namespace(), dimension.path());
        var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
        return level == null ? ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT)
                : readMaterial(level, new BlockPos(cell.x(), cell.y(), cell.z()));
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
}
