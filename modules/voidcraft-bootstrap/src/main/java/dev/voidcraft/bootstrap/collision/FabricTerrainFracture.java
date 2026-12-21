package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.adapter.fabric.match.MatchBlockGuard;
import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.TerrainFracture;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;
import java.util.function.BiPredicate;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** The anonymous server actor has no player's privileges. Claims can veto through Fabric's before-break event. */
public final class FabricTerrainFracture implements TerrainFracture.World {
    private final MinecraftServer server;
    private final BiPredicate<ServerLevel, BlockPos> shipyard;

    public FabricTerrainFracture(MinecraftServer server, BiPredicate<ServerLevel, BlockPos> shipyard) {
        this.server = server;
        this.shipyard = shipyard;
    }

    @Override
    public Optional<TerrainFracture.Edit> prepare(DimensionKey dimension, BlockCell cell, Sample expected) {
        if (!server.isSameThread()) { return Optional.empty(); }
        BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
        for (var level : server.getAllLevels()) {
            var key = level.dimension().location();
            if (!key.getNamespace().equals(dimension.namespace()) || !key.getPath().equals(dimension.path())) {
                continue;
            }
            if (!permitted(level, pos)) { return Optional.empty(); }
            BlockState state = level.getBlockState(pos);
            var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (!id.getNamespace().equals(expected.type().namespace()) || !id.getPath().equals(expected.type().path())
                    || !eligibleState(state, state.getDestroySpeed(level, pos))) {
                return Optional.empty();
            }
            return Optional.of(() -> remove(level, pos, state));
        }
        return Optional.empty();
    }

    /**
     * State-only veto for surveying the ground before ownership. A positive
     * answer is not permission to excavate. Position checks, break events
     * and the final identity check still belong to prepare and remove.
     *
     * @param state current server block
     * @param hardness measured destroy speed at that position
     * @return true if the state can be considered for an edit
     */
    public static boolean eligibleState(BlockState state, double hardness) {
        return !persistentFoliage(state) && !state.hasBlockEntity() && state.getFluidState().isEmpty()
                && hardness >= 0 && Double.isFinite(hardness);
    }

    static boolean persistentFoliage(BlockState state) {
        return state.getBlock() instanceof LeavesBlock && state.getValue(LeavesBlock.PERSISTENT);
    }

    private boolean remove(ServerLevel level, BlockPos pos, BlockState state) {
        if (!server.isSameThread() || server.getLevel(level.dimension()) != level
                || !permitted(level, pos) || level.getBlockState(pos) != state) { return false; }
        var actor = FakePlayer.get(level);
        if (!actor.mayInteract(level, pos) || !PlayerBlockBreakEvents.BEFORE.invoker()
                .beforeBlockBreak(level, actor, pos, state, null)) { return false; }
        // A callback may itself modify the cell. Suppress drops and cascading, unbudgeted neighbour edits.
        return permitted(level, pos) && level.getBlockState(pos) == state
                && level.setBlock(pos, Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
    }

    private boolean permitted(ServerLevel level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || shipyard.test(level, pos) || MatchBlockGuard.guarded(level, pos)
                || level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) { return false; }
        int radius = server.getSpawnProtectionRadius();
        if (radius <= 0 || !level.dimension().equals(Level.OVERWORLD)) { return true; }
        var spawn = level.getSharedSpawnPos();
        return Math.max(Math.abs(spawn.getX() - pos.getX()), Math.abs(spawn.getZ() - pos.getZ())) > radius;
    }
}
