package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.bootstrap.space.SpaceRuntime;
import dev.voidcraft.domain.transporter.TransportStations;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * The server's stations for the transporter (ADR-0152 Amendment 22): the space content's block-built stations and
 * derelicts (ADR-0109), read through {@link SpaceRuntime}, and the world blocks a landing on one stands on, read
 * without loading a chunk. Server thread only.
 */
public final class FabricTransportStations implements TransportStations {

    /** How many structures' content records are remembered between a listing and a demand. */
    private static final int REMEMBERED = 64;

    private final MinecraftServer server;
    private final Supplier<SpaceRuntime> space;
    private final Map<CelestialKey, SpaceObject> objects = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<CelestialKey, SpaceObject> eldest) {
            return size() > REMEMBERED;
        }
    };

    /**
     * @param server the server
     * @param space the space runtime, or null before it starts and after it stops
     */
    public FabricTransportStations(MinecraftServer server, Supplier<SpaceRuntime> space) {
        this.server = Objects.requireNonNull(server, "server");
        this.space = Objects.requireNonNull(space, "space");
    }

    @Override
    public List<Station> near(DimensionKey dimension, WorldPoint at, double rangeMetres, int limit) {
        SpaceRuntime runtime = space.get();
        if (runtime == null || !DimensionGravity.SPACE.equals(dimension)) {
            // ADR-0109's content lives in the space dimension alone.
            return List.of();
        }
        List<Station> out = new ArrayList<>();
        for (SpaceObject object : runtime.structuresNear(at, rangeMetres, limit)) {
            objects.put(object.key(), object);
            out.add(new Station(object.key(), runtime.structureName(object), dimension, object.position(),
                    object.radiusMetres()));
        }
        return List.copyOf(out);
    }

    @Override
    public void demand(Station station, long holdTicks) {
        SpaceRuntime runtime = space.get();
        SpaceObject object = objects.get(station.key());
        if (runtime != null && object != null) {
            runtime.demandDestination(object, holdTicks);
        }
    }

    @Override
    public boolean ready(Station station) {
        SpaceRuntime runtime = space.get();
        return runtime != null && runtime.structureReady(station.key());
    }

    @Override
    public boolean floor(DimensionKey dimension, BlockCell cell) {
        ServerLevel level = level(dimension);
        BlockPos pos = pos(cell);
        if (level == null || !level.isLoaded(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return !state.isAir() && state.isFaceSturdy(level, pos, Direction.UP);
    }

    @Override
    public boolean clear(DimensionKey dimension, BlockCell cell) {
        ServerLevel level = level(dimension);
        BlockPos pos = pos(cell);
        if (level == null || !level.isLoaded(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty();
    }

    @Override
    public boolean occupied(DimensionKey dimension, BlockCell feet) {
        ServerLevel level = level(dimension);
        if (level == null) {
            return false;
        }
        AABB body = new AABB(feet.x(), feet.y(), feet.z(), feet.x() + 1.0, feet.y() + 2.0, feet.z() + 1.0);
        return !level.getEntitiesOfClass(Player.class, body, Player::isAlive).isEmpty();
    }

    @Override
    public List<java.util.UUID> standingAt(DimensionKey dimension, BlockCell feet) {
        ServerLevel level = level(dimension);
        if (level == null) {
            return List.of();
        }
        AABB body = new AABB(feet.x(), feet.y(), feet.z(), feet.x() + 1.0, feet.y() + 1.0, feet.z() + 1.0);
        List<java.util.UUID> out = new ArrayList<>();
        for (Player player : level.getEntitiesOfClass(Player.class, body, Player::isAlive)) {
            out.add(player.getUUID());
        }
        return List.copyOf(out);
    }

    private ServerLevel level(DimensionKey dimension) {
        return server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path())));
    }

    private static BlockPos pos(BlockCell cell) {
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }
}
