package dev.voidcraft.bootstrap.config;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** The configured arena and the destination for operator-directed lobby moves. */
public final class ServerLocations {

    private final MinecraftServer server;
    private final ServerConfig config;

    public ServerLocations(MinecraftServer server, ServerConfig config) {
        this.server = server;
        this.config = config;
    }

    public List<String> check() {
        var arena = config.arena();
        BlockRegion area = arena.volume();
        ServerLevel arenaLevel = level(arena.dimension(), "arena.dimension");
        checkBounds(arenaLevel, pos(area.min()), "arena");
        checkBounds(arenaLevel, pos(area.max()), "arena");
        LobbyDestination lobby = lobby();
        if (config.lobby().isPresent() && !safeLanding(lobby)) {
            throw new IllegalArgumentException("lobby must have a solid floor and two clear, dry blocks");
        }
        return List.of("arena bounds check ready: " + arena,
                "lobby bounds check ready: " + lobby.level().dimension().location() + " " + lobby.position());
    }

    public boolean moveToLobby(UUID id) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player == null) {
            return false;
        }
        LobbyDestination lobby;
        try {
            lobby = lobby();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        BlockPos feet = lobby.position();
        ServerLevel level = lobby.level();
        if (!safeLanding(lobby)) {
            return false;
        }
        player.stopRiding();
        player.teleportTo(level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, player.getYRot(),
                player.getXRot());
        return true;
    }

    private LobbyDestination lobby() {
        Optional<ServerConfig.Lobby> configured = config.lobby();
        ServerLevel level = configured.map(value -> level(value.dimension(), "lobby.dimension"))
                .orElseGet(server::overworld);
        BlockPos feet = configured.map(value -> pos(value.cell())).orElseGet(level::getSharedSpawnPos);
        checkBounds(level, feet.below(), "lobby");
        checkBounds(level, feet.above(), "lobby");
        var arena = config.arena();
        if (level.dimension().location().toString().equals(arena.dimension().toString())
                && arena.volume().contains(new BlockCell(feet.getX(), feet.getY(), feet.getZ()))) {
            throw new IllegalArgumentException("lobby must be outside the arena volume");
        }
        return new LobbyDestination(level, feet);
    }

    private static boolean safeLanding(LobbyDestination destination) {
        ServerLevel level = destination.level();
        BlockPos feet = destination.position();
        BlockPos head = feet.above();
        BlockPos floor = feet.below();
        return level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                && level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                && level.getBlockState(head).getCollisionShape(level, head).isEmpty()
                && level.getFluidState(feet).isEmpty() && level.getFluidState(head).isEmpty();
    }

    private ServerLevel level(DimensionKey dimension, String key) {
        var id = new ResourceLocation(dimension.namespace(), dimension.path());
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
        if (level == null) {
            throw new IllegalArgumentException(key + " must be a loaded dimension, got " + id);
        }
        return level;
    }

    private static void checkBounds(ServerLevel level, BlockPos block, String key) {
        if (!level.getWorldBorder().isWithinBounds(block) || level.isOutsideBuildHeight(block)) {
            throw new IllegalArgumentException(key + " must fit inside the world border and build heights "
                    + level.getMinBuildHeight() + ".." + (level.getMaxBuildHeight() - 1) + ", got " + block);
        }
    }

    private static BlockPos pos(BlockCell cell) {
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }

    private record LobbyDestination(ServerLevel level, BlockPos position) {
    }
}
