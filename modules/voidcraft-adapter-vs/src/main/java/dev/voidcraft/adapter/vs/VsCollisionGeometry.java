package dev.voidcraft.adapter.vs;

import dev.voidcraft.adapter.vs.contact.ContactMaterial;
import dev.voidcraft.adapter.vs.contact.ShipBuild;
import dev.voidcraft.adapter.vs.contact.TerrainCapture;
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
import java.util.List;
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
import net.minecraft.world.phys.shapes.Shapes;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.common.BlockStateInfo;

/** Game-thread-only geometry for the witness tracker. Chunk reads never request loading. */
public final class VsCollisionGeometry implements CollisionGeometryPort, CollisionMaterialPort {
    private static final List<BlockCollisionBox> UNIT_BOX = List.of(BlockCollisionBox.FULL_CELL);
    private static final Cell EMPTY = new Cell(Shape.EMPTY, 0);
    private static final Cell UNAVAILABLE = new Cell(Shape.UNAVAILABLE, 0);
    private static final ResourceLocation BREACH_FIELD = new ResourceLocation("voidcraft", "breach_field");
    private final VsShipAdapter ships;
    private final StateShapes shapes = new StateShapes();

    /**
     * Advance an owned-contact survey on its level's server thread. Only
     * verified air is skipped. The caller prices every other state, including
     * unbreakable terrain, and invalidates the generation on a world change.
     * No level or chunk reference is handed to the worker that builds the grid.
     */
    public static boolean captureTerrain(ServerLevel level, TerrainCapture capture, long generation,
            java.util.function.BooleanSupplier permits,
            java.util.function.BiFunction<BlockPos, BlockState, ContactMaterial.Cell> measure) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("terrain capture outside server thread");
        }
        return capture.advance(generation, new TerrainCapture.Source() {
            private LevelChunk chunk;

            @Override
            public boolean resident(int x, int z) {
                if (ValkyrienSkies.api().isChunkInShipyard(level, x >> 4, z >> 4)) { return false; }
                chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                return chunk != null;
            }

            @Override
            public boolean emptySection(int x, int y, int z) {
                int section = y >> 4;
                if (section < level.getMinSection() || section >= level.getMaxSection()) {
                    throw new IllegalArgumentException("survey outside build height");
                }
                return chunk.getSection(section - level.getMinSection()).hasOnlyAir();
            }

            @Override
            public ContactMaterial.Cell read(int x, int y, int z) {
                var at = new BlockPos(x, y, z);
                var state = chunk.getBlockState(at);
                return state.isAir() ? null : measure.apply(at, state);
            }
        }, permits);
    }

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
        var bounds = new TerrainSectionBounds();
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
                // Clip each section to columns which reach its base. A single high outcrop must
                // not spend the entire query allowance on air above the rest of the slope.
                bounds.reset(x << 4, z << 4);
                for (int cx = minX; cx <= maxX; cx++) {
                    for (int cz = minZ; cz <= maxZ; cz++) {
                        bounds.include(cx, cz, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, cx & 15, cz & 15));
                    }
                }
                for (int y = lowY; y <= highY; y++) {
                    if (chunk.getSection(y - level.getMinSection()).hasOnlyAir()) {
                        continue;
                    }
                    var region = bounds.clip(Math.max(lo.y(), y << 4), Math.min(hi.y(), (y << 4) + 15));
                    if (region != null) {
                        result.add(region);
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
        return shapes.read(level, cell);
    }

    @Override
    public long motionGeneration(ShipHandle ship) {
        return ships.collisionMotionGeneration(ship);
    }

    @Override
    public boolean onlyHullRemovalsSince(ShipHandle ship, long generation) {
        return ships.onlyHullRemovalsSince(ship, generation);
    }

    @Override
    public List<BlockCell> removedFullCells(ShipHandle ship, long generation, long capturedNanos) {
        return ships.removedFullCells(ship, generation, capturedNanos);
    }

    @Override
    public Cell hullCell(ShipHandle ship, BlockCell cell) {
        var dimension = ships.collisionDimension(ship);
        return dimension == null ? UNAVAILABLE : shapes.read(ships.levelOf(dimension), cell);
    }

    /** Both suppliers revalidate ship epochs, dimensions and geometry around each server slice. */
    public VsHullSurvey surveyHulls(ShipHandle first, ShipHandle second,
            java.util.function.BiConsumer<ShipBuild.Voxel, BlockState> observe) {
        var dimension = ships.collisionDimension(first);
        var level = dimension == null ? null : ships.levelOf(dimension);
        if (level == null || !level.getServer().isSameThread())
            throw new IllegalStateException("hull survey needs a live server level");
        return new VsHullSurvey(() -> binding(first, level), () -> binding(second, level), (side, x, y, z) -> {
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null || level.isOutsideBuildHeight(y))
                throw new IllegalStateException("missing shipyard cell");
            var at = new BlockPos(x, y, z);
            var state = chunk.getBlockState(at);
            if (state.isAir()) return null;
            var handle = side == 0 ? first : second;
            var sample = hullMaterial(handle, new BlockCell(x, y, z)).orElseThrow();
            var cell = ContactMaterial.Cell.sampled(side, x, y, z, state.toString(), sample);
            kotlin.Pair<Double, ?> info = BlockStateInfo.INSTANCE.get(state);
            if (info == null) throw new IllegalStateException("unresolved ship block mass");
            var voxel = new ShipBuild.Voxel(cell, info.getFirst());
            observe.accept(voxel, state);
            return voxel;
        });
    }

    /** Re-read the owned cell on the server thread after a visible state change.
     * This checks the physical sample only. It grants no permission to edit.
     */
    public boolean unchangedHullMaterial(ServerLevel level, ShipHandle ship, ShipBuild.Voxel surveyed,
            BlockState current) {
        if (!level.getServer().isSameThread() || current.isAir()) return false;
        var dimension = ships.collisionDimension(ship);
        if (dimension == null || ships.levelOf(dimension) != level) return false;
        var c = surveyed.cell();
        var chunk = level.getChunkSource().getChunkNow(c.x() >> 4, c.z() >> 4);
        var at = new BlockPos(c.x(), c.y(), c.z());
        if (chunk == null || chunk.getBlockState(at) != current || !ships.ownsCollisionCell(ship, level, at))
            return false;
        var sample = readMaterial(level, at);
        if (!sample.isAvailable()) return false;
        kotlin.Pair<Double, ?> info = BlockStateInfo.INSTANCE.get(current);
        return info != null && surveyed.matchesSample(current.toString(), sample.orElseThrow(), info.getFirst());
    }

    private VsHullSurvey.Hull binding(ShipHandle ship, ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("off-thread hull survey");
        var dimension = ships.collisionDimension(ship);
        if (dimension == null || ships.levelOf(dimension) != level)
            throw new IllegalStateException("changed ship dimension");
        return new VsHullSurvey.Hull(ship, dimension, ships.blocks().extentOf(ship).orElseThrow(),
                motionGeneration(ship));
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
        var nativeShape = state.getCollisionShape(blocks, pos);
        if (nativeShape.isEmpty()) {
            return Sample.EMPTY;
        }
        // Reuse only the canonical cube. Query shape and material at the live
        // position even for repeated states, including neighbour-dependent ones.
        List<BlockCollisionBox> shape = nativeShape == Shapes.block() ? UNIT_BOX : boxes(nativeShape);
        return new Sample(new BlockTypeId(id.getNamespace(), id.getPath()), true,
                state.getDestroySpeed(blocks, pos), state.getBlock().getExplosionResistance(), shape);
    }

    private static List<BlockCollisionBox> boxes(net.minecraft.world.phys.shapes.VoxelShape nativeShape) {
        List<BlockCollisionBox> shape = new ArrayList<>();
        nativeShape.forAllBoxes((minX, minY, minZ, maxX, maxY, maxZ) -> {
            if (shape.size() == Sample.MAX_SHAPE_BOXES) {
                throw new UnresolvedMaterialShape();
            }
            shape.add(new BlockCollisionBox(minX, minY, minZ, maxX, maxY, maxZ));
        });
        return shape;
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

    /**
     * Game-thread cache of intrinsic collision shapes only. Never cache the state at a
     * position, a chunk, or its residency. A slot collision simply recomputes the shape.
     */
    static final class StateShapes {
        private static final int SLOTS = 256;
        private final BlockState[] states = new BlockState[SLOTS];
        private final Cell[] cells = new Cell[SLOTS];

        Cell read(ServerLevel level, BlockCell cell) {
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
            return of(chunk.getBlockState(pos), pos);
        }

        Cell of(BlockState state, BlockPos pos) {
            if (state.isAir()) {
                return EMPTY;
            }
            int id = Block.getId(state);
            int slot = id & (SLOTS - 1);
            if (states[slot] == state && cells[slot].stateId() == id) {
                return cells[slot];
            }
            if (BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(BREACH_FIELD)) {
                return EMPTY;
            }
            if (state.getBlock().hasDynamicShape()) {
                return new Cell(Shape.PARTIAL, id);
            }
            var shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, pos);
            if (shape.isEmpty()) {
                return EMPTY;
            }
            var result = new Cell(Block.isShapeFullBlock(shape) ? Shape.FULL_CELL : Shape.PARTIAL, id);
            cells[slot] = result;
            states[slot] = state;
            return result;
        }
    }
}
