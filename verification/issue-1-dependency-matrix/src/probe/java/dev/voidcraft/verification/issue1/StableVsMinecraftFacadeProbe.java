package dev.voidcraft.verification.issue1;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.joml.primitives.AABBdc;
import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.util.GameTickOnly;
import org.valkyrienskies.core.api.world.ServerShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.api.VsApi;

/**
 * Java deliberately probes the Minecraft-typed facade. Loom remaps the JVM
 * descriptors to Mojang names, while Kotlin metadata in the release artifact
 * still names intermediary classes; the ADR records that mapping limitation.
 */
final class StableVsMinecraftFacadeProbe {
    private StableVsMinecraftFacadeProbe() {
    }

    @GameTickOnly
    static void lookup(
        MinecraftServer server,
        Level level,
        BlockPos blockPos,
        ChunkPos chunkPos,
        AABBdc aabbInWorld,
        long shipId
    ) {
        VsApi api = ValkyrienSkies.api();
        String dimensionId = api.getDimensionId(level);
        ServerShipWorld world = api.getServerShipWorld(server);

        ServerShip byId = world == null ? null : world.getAllShips().getById(shipId);
        LoadedServerShip loadedById = world == null ? null : world.getLoadedShips().getById(shipId);
        ServerShip byChunk = world == null
            ? null
            : world.getAllShips().getByChunkPos(chunkPos.x, chunkPos.z, dimensionId);
        Iterable<LoadedServerShip> inWorldAabb = world == null
            ? null
            : world.getLoadedShips().getIntersecting(aabbInWorld, dimensionId);

        Ship managingBlock = api.getShipManagingBlock(level, blockPos);
        Ship managingChunk = api.getShipManagingChunk(level, chunkPos);
        Iterable<Ship> intersecting = api.getShipsIntersecting(level, aabbInWorld);

        Ship facadeById = ValkyrienSkies.getShipById(level, shipId);
        Ship facadeBlock = ValkyrienSkies.getShipManagingBlock(level, blockPos);
        Ship facadeChunk = ValkyrienSkies.getShipManagingChunk(level, chunkPos);
        Iterable<Ship> facadeIntersecting = ValkyrienSkies.getShipsIntersecting(level, aabbInWorld);

        consume(
            byId,
            loadedById,
            byChunk,
            inWorldAabb,
            managingBlock,
            managingChunk,
            intersecting,
            facadeById,
            facadeBlock,
            facadeChunk,
            facadeIntersecting
        );
    }

    private static void consume(Object... values) {
        // Compile-only contract probe.
    }
}
