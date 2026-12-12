package dev.voidcraft.bootstrap.drone;

import dev.voidcraft.adapter.fabric.drone.RepairDroneEntity;
import dev.voidcraft.domain.drone.DroneAirspace;
import dev.voidcraft.domain.drone.DroneCarrierMotion;
import dev.voidcraft.domain.drone.DroneSweepVolume;
import dev.voidcraft.domain.drone.DroneWorldObstacles;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToLongFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;

/** Current world obstacles outside the owner's hull, behind the Ship API and explicit frame conversions. */
public final class DroneWorldGeometry implements DroneWorldObstacles {
    public static final int SHIP_READS_PER_TICK = 4_096;
    public static final int SERVER_READS_PER_TICK = 16_384;
    private static final int MAX_NEIGHBOURS = 16;
    private static final int MAX_ENTITIES = 32;
    private static final int MAX_SHAPE_PARTS = 64;
    private final MinecraftServer server;
    private final ShipDirectory directory;
    private final ShipStatePort states;
    private final ShipLocatorPort locator;
    private final ShipBlockPort blocks;
    private final ToLongFunction<ShipKey> engineId;
    private final Map<ShipHandle, Optional<ShipFrame>> frames = new HashMap<>();
    private final Map<ShipHandle, Optional<ShipFrame>> previousFrames = new HashMap<>();
    private final Map<ShipKey, Integer> used = new HashMap<>();
    private final Map<Query, DroneAirspace.Passage> results = new HashMap<>();
    private long tick = Long.MIN_VALUE;
    private int serverUsed;

    public DroneWorldGeometry(MinecraftServer server, ShipDirectory directory, ShipStatePort states,
            ShipLocatorPort locator, ShipBlockPort blocks, ToLongFunction<ShipKey> engineId) {
        this.server = Objects.requireNonNull(server, "server");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.states = Objects.requireNonNull(states, "states");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.engineId = Objects.requireNonNull(engineId, "engineId");
    }

    @Override
    public DroneAirspace.Passage clearance(ShipKey ship, ModelPoint from, ModelPoint to,
            DroneAirframeBounds body, TickStamp now) {
        reset(now);
        Query query = new Query(ship, from, to, body);
        DroneAirspace.Passage cached = results.get(query);
        if (cached != null) {
            return cached;
        }
        DroneAirspace.Passage result = inspect(query);
        if (result != DroneAirspace.Passage.UNKNOWN && results.size() < 512) {
            results.put(query, result);
        }
        return result;
    }

    private void reset(TickStamp now) {
        if (tick != now.tick()) {
            previousFrames.clear();
            if (now.tick() == tick + 1) {
                previousFrames.putAll(frames);
            }
            tick = now.tick();
            serverUsed = 0;
            used.clear();
            frames.clear();
            results.clear();
        }
    }

    @Override
    public void forget(ShipKey ship) {
        frames.keySet().removeIf(handle -> handle.ship().equals(ship));
        previousFrames.keySet().removeIf(handle -> handle.ship().equals(ship));
        results.keySet().removeIf(query -> query.ship.equals(ship));
    }

    @Override
    public DroneAirspace.PoseStep stabilizePose(ShipKey ship, ModelPoint pose, DroneAirframeBounds body,
            TickStamp now) {
        reset(now);
        ShipHandle owner = directory.resolve(ship).value().orElse(null);
        ShipFrame current = owner == null ? null : frame(owner);
        ShipFrame previous = previousFrames.getOrDefault(owner, Optional.empty()).orElse(null);
        if (current == null || !current.isUnitScale()) {
            return new DroneAirspace.PoseStep(pose, DroneAirspace.Passage.UNKNOWN);
        }
        if (previous == null || !previous.isUnitScale() || !previous.dimension().equals(current.dimension())) {
            return new DroneAirspace.PoseStep(pose, clearance(ship, pose, pose, body, now));
        }
        DroneCarrierMotion.Segment carried = DroneCarrierMotion.segment(previous, current, pose, body);
        DroneAirspace.Passage passage = clearance(ship, carried.from(), carried.to(), carried.body(), now);
        return new DroneAirspace.PoseStep(passage == DroneAirspace.Passage.OPEN ? pose : carried.from(), passage);
    }

    private DroneAirspace.Passage inspect(Query query) {
        if (query.to.minus(query.from).length() > 32 || !spend(query.ship)) {
            return DroneAirspace.Passage.UNKNOWN;
        }
        ShipHandle owner = directory.resolve(query.ship).value().orElse(null);
        ShipFrame carrier = owner == null ? null : frame(owner);
        if (carrier == null || !carrier.isUnitScale()) {
            return DroneAirspace.Passage.UNKNOWN;
        }
        var dimension = carrier.dimension();
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path())));
        if (level == null) {
            return DroneAirspace.Passage.UNKNOWN;
        }
        DroneSweepVolume world = new DroneSweepVolume(carrier, query.from, query.to, query.body, null);
        BlockCollisionBox broad = world.bounds();
        WorldAabb boundary = new WorldAabb(dimension, new WorldPoint(broad.minX(), broad.minY(), broad.minZ()),
                new WorldPoint(broad.maxX(), broad.maxY(), broad.maxZ()));
        var neighbours = locator.shipsIntersecting(boundary);
        if (!neighbours.isAvailable() || neighbours.orElseThrow().size() > MAX_NEIGHBOURS) {
            return DroneAirspace.Passage.UNKNOWN;
        }
        for (ShipHandle neighbour : neighbours.orElseThrow()) {
            if (neighbour.equals(owner)) {
                continue;
            }
            ShipFrame other = frame(neighbour);
            if (other == null || !other.isUnitScale() || !other.dimension().equals(dimension)) {
                return DroneAirspace.Passage.UNKNOWN;
            }
            var extent = blocks.extentOf(neighbour);
            if (!extent.isAvailable()) {
                return DroneAirspace.Passage.UNKNOWN;
            }
            DroneSweepVolume local = new DroneSweepVolume(carrier, query.from, query.to, query.body, other);
            DroneAirspace.Passage passage = neighbour(query.ship, neighbour, local, extent.orElseThrow());
            if (passage != DroneAirspace.Passage.OPEN) {
                return passage;
            }
        }
        List<Entity> candidates = new ArrayList<>();
        long ownEngine = engineId.applyAsLong(query.ship);
        // Limit candidates rather than matches: a dense cloud of non-intersecting bodies must not run
        // an unbounded number of oriented narrow-phase tests while looking for the first hit.
        level.getEntities(EntityTypeTest.forClass(Entity.class), aabb(broad), entity -> true,
                candidates, MAX_ENTITIES + 1);
        if (candidates.size() > MAX_ENTITIES) {
            return DroneAirspace.Passage.UNKNOWN;
        }
        for (Entity entity : candidates) {
            if (!spend(query.ship)) {
                return DroneAirspace.Passage.UNKNOWN;
            }
            if (entity.isAlive() && !entity.isSpectator()
                    && !(entity instanceof RepairDroneEntity drone && drone.ship() == ownEngine)
                    && intersects(world, entity.getBoundingBox())) {
                return DroneAirspace.Passage.BLOCKED;
            }
        }
        return terrain(query.ship, carrier, level, world);
    }

    private DroneAirspace.Passage neighbour(ShipKey owner, ShipHandle neighbour, DroneSweepVolume volume,
            BlockRegion extent) {
        BlockCollisionBox b = volume.bounds();
        int x0 = Math.max(extent.min().x(), (int) Math.floor(b.minX()) - 1);
        int y0 = Math.max(extent.min().y(), (int) Math.floor(b.minY()) - 1);
        int z0 = Math.max(extent.min().z(), (int) Math.floor(b.minZ()) - 1);
        int x1 = Math.min(extent.max().x(), (int) Math.floor(b.maxX()) + 1);
        int y1 = Math.min(extent.max().y(), (int) Math.floor(b.maxY()) + 1);
        int z1 = Math.min(extent.max().z(), (int) Math.floor(b.maxZ()) + 1);
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    if (!spend(owner)) {
                        return DroneAirspace.Passage.UNKNOWN;
                    }
                    // A one-cell ownership halo includes shapes protruding beyond their block (fences).
                    if (!volume.intersects(new BlockCollisionBox(x - 1, y - 1, z - 1, x + 2, y + 2, z + 2))) {
                        continue;
                    }
                    var shapes = blocks.collisionShape(neighbour, new BlockCell(x, y, z));
                    if (!shapes.isAvailable() || shapes.orElseThrow().size() > MAX_SHAPE_PARTS) {
                        return DroneAirspace.Passage.UNKNOWN;
                    }
                    for (BlockCollisionBox shape : shapes.orElseThrow()) {
                        if (!spend(owner)) {
                            return DroneAirspace.Passage.UNKNOWN;
                        }
                        if (volume.intersects(move(shape, x, y, z))) {
                            return DroneAirspace.Passage.BLOCKED;
                        }
                    }
                }
            }
        }
        return DroneAirspace.Passage.OPEN;
    }

    private DroneAirspace.Passage terrain(ShipKey owner, ShipFrame carrier, ServerLevel level,
            DroneSweepVolume volume) {
        BlockCollisionBox b = volume.bounds();
        int minX = (int) Math.floor(b.minX()) - 1, maxX = (int) Math.floor(b.maxX()) + 1;
        int minY = Math.max(level.getMinBuildHeight(), (int) Math.floor(b.minY()) - 1);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, (int) Math.floor(b.maxY()) + 1);
        int minZ = (int) Math.floor(b.minZ()) - 1, maxZ = (int) Math.floor(b.maxZ()) + 1;
        for (int sx = Math.floorDiv(minX, 16); sx <= Math.floorDiv(maxX, 16); sx++) {
            for (int sz = Math.floorDiv(minZ, 16); sz <= Math.floorDiv(maxZ, 16); sz++) {
                for (int sy = Math.floorDiv(minY, 16); sy <= Math.floorDiv(maxY, 16); sy++) {
                    if (!spend(owner)) {
                        return DroneAirspace.Passage.UNKNOWN;
                    }
                    if (locator.shipManagingChunkAt(carrier.dimension(),
                            new WorldPoint(sx * 16.0 + .5, sy * 16.0 + .5, sz * 16.0 + .5)).isPresent()) {
                        continue; // shipyard storage is accounted for by the owning hull, never as terrain
                    }
                    var chunk = level.getChunkSource().getChunkNow(sx, sz);
                    if (chunk == null) {
                        return DroneAirspace.Passage.UNKNOWN;
                    }
                    var section = chunk.getSection(sy - level.getMinSection());
                    if (section.hasOnlyAir()) {
                        continue;
                    }
                    for (int x = Math.max(minX, sx * 16); x <= Math.min(maxX, sx * 16 + 15); x++) {
                        for (int y = Math.max(minY, sy * 16); y <= Math.min(maxY, sy * 16 + 15); y++) {
                            for (int z = Math.max(minZ, sz * 16); z <= Math.min(maxZ, sz * 16 + 15); z++) {
                                if (!spend(owner)) {
                                    return DroneAirspace.Passage.UNKNOWN;
                                }
                                if (!volume.intersects(new BlockCollisionBox(x - 1, y - 1, z - 1,
                                        x + 2, y + 2, z + 2))) {
                                    continue;
                                }
                                BlockPos pos = new BlockPos(x, y, z);
                                var state = level.getBlockState(pos);
                                List<AABB> shapes = state.getCollisionShape(level, pos).toAabbs();
                                if (shapes.size() > MAX_SHAPE_PARTS) {
                                    return DroneAirspace.Passage.UNKNOWN;
                                }
                                for (AABB part : shapes) {
                                    if (!spend(owner)) {
                                        return DroneAirspace.Passage.UNKNOWN;
                                    }
                                    if (intersects(volume, part.move(x, y, z))) {
                                        return DroneAirspace.Passage.BLOCKED;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return DroneAirspace.Passage.OPEN;
    }

    private ShipFrame frame(ShipHandle handle) {
        return frames.computeIfAbsent(handle, key -> states.frameOf(key).value()).orElse(null);
    }

    private boolean spend(ShipKey ship) {
        int local = used.getOrDefault(ship, 0);
        if (local >= SHIP_READS_PER_TICK || serverUsed >= SERVER_READS_PER_TICK) {
            return false;
        }
        used.put(ship, local + 1);
        serverUsed++;
        return true;
    }

    private static AABB aabb(BlockCollisionBox box) {
        return new AABB(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }

    private static boolean intersects(DroneSweepVolume volume, AABB box) {
        if (box.minX >= box.maxX || box.minY >= box.maxY || box.minZ >= box.maxZ) {
            return false;
        }
        return volume.intersects(new BlockCollisionBox(box.minX, box.minY, box.minZ,
                box.maxX, box.maxY, box.maxZ));
    }

    private static BlockCollisionBox move(BlockCollisionBox b, int x, int y, int z) {
        return new BlockCollisionBox(b.minX() + x, b.minY() + y, b.minZ() + z,
                b.maxX() + x, b.maxY() + y, b.maxZ() + z);
    }

    private record Query(ShipKey ship, ModelPoint from, ModelPoint to, DroneAirframeBounds body) {
    }
}
