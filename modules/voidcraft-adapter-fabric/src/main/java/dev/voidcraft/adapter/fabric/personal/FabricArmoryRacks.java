package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.ArmoryRackPort;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * The armory racks the domain charges (ADR-0149). A ship's ship-local cell is the rack block's own position in its
 * level, so the rack is found where it stands; one whose chunk is not loaded wants nothing and is served nothing.
 */
public final class FabricArmoryRacks implements ArmoryRackPort {

    private final MinecraftServer server;

    /** @param server the running server */
    public FabricArmoryRacks(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public int demandWatts(DimensionKey dimension, ShipKey ship, BlockCell cell) {
        ArmoryRackBlockEntity rack = rackAt(dimension, cell);
        return rack == null ? 0 : rack.demandWatts(server.overworld().getGameTime());
    }

    @Override
    public void deliver(DimensionKey dimension, ShipKey ship, BlockCell cell, int servedWatts, long tick) {
        ArmoryRackBlockEntity rack = rackAt(dimension, cell);
        if (rack != null) {
            rack.deliver(servedWatts, server.overworld().getGameTime());
        }
    }

    private ArmoryRackBlockEntity rackAt(DimensionKey dimension, BlockCell cell) {
        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation id = level.dimension().location();
            if (!id.getNamespace().equals(dimension.namespace()) || !id.getPath().equals(dimension.path())) {
                continue;
            }
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            if (!level.isLoaded(pos)) {
                return null;
            }
            return level.getBlockEntity(pos) instanceof ArmoryRackBlockEntity rack ? rack : null;
        }
        return null;
    }
}
