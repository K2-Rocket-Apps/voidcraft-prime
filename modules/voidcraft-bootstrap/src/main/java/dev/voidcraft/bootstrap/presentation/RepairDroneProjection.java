package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.drone.DroneBayControllerBlockEntity;
import dev.voidcraft.adapter.fabric.drone.RepairDroneEntity;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** Reconciles transient vanilla tracking entities to installed fleets after the simulation tick. */
public final class RepairDroneProjection {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private final Map<DroneId, RepairDroneEntity> tracked = new HashMap<>();
    private final BiPredicate<ShipKey, UUID> hidden;

    public RepairDroneProjection(BiPredicate<ShipKey, UUID> hidden) {
        this.hidden = hidden;
    }

    public void tick(MinecraftServer server, ReplicatedShips ships, RepairDroneSystem drones) {
        Set<DroneId> present = new HashSet<>();
        for (var handle : ships.directory().activeShips()) {
            if (!drones.fitted(handle.ship())) {
                continue;
            }
            var frame = ships.state().frameOf(handle);
            var engine = ships.engineIdFor(handle.ship());
            if (!frame.isAvailable() || engine.isEmpty()) {
                continue;
            }
            ShipFrame live = frame.orElseThrow();
            var dimension = live.dimension();
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION,
                    new ResourceLocation(dimension.namespace(), dimension.path())));
            if (level == null) {
                continue;
            }
            for (DroneView drone : drones.fleet(handle.ship()).orElseThrow().drones()) {
                if (drone.state() == DroneState.DESTROYED) {
                    continue;
                }
                DroneBaySite bay = drones.homeBay(drone.id()).orElseThrow();
                publish(level, live, engine.get(), handle, bay, drones, drone, drones.workTarget(drone.id()),
                        drones.workKind(drone.id()), drones.workSupport(drone.id()).map(RepairDroneProjection::pos),
                        drones.reservedPart(drone.id()).map(Object::toString).orElse(""));
                present.add(drone.id());
            }
        }
        tracked.entrySet().removeIf(entry -> {
            if (present.contains(entry.getKey())) {
                return false;
            }
            entry.getValue().discard();
            return true;
        });
    }

    private void publish(ServerLevel level, ShipFrame live, long engine, ShipHandle handle, DroneBaySite site,
            RepairDroneSystem drones, DroneView drone,
            Optional<RepairTarget> target, Optional<RepairKind> workKind, Optional<BlockPos> support, String part) {
        BlockPos dock = pos(site.dock());
        ModelPoint pose = drone.pose();
        int released = 100;
        if ((drone.state().docked() || drone.state() == DroneState.DOCKING)
                && level.getBlockEntity(dock.below()) instanceof DroneBayControllerBlockEntity bay) {
            released = bay.motion().released();
            bay.setOccupantGrade(drone.grade());
        }
        boolean starboard = site.design() == DroneBayDesign.STRAKE_STARBOARD;
        RepairDroneEntity entity = tracked.get(drone.id());
        boolean spawn = entity == null || entity.isRemoved() || entity.level() != level;
        if (spawn) {
            if (entity != null) {
                entity.discard();
            }
            entity = new RepairDroneEntity(RepairDroneEntity.type, level);
            entity.restrictTracking(player -> !hidden.test(drone.id().ship(), player.getUUID()));
        }
        Optional<BlockPos> cell = target.map(work -> pos(work instanceof RepairTarget.Block block
                ? block.cell() : ((RepairTarget.Component) work).cell()));
        int tool = workKind.map(kind -> switch (kind) {
            case COMPONENT, CONSOLE, EMERGENCY_CABLE, MAINTAIN_EMERGENCY_CABLE -> 1;
            case SUPPRESS_HAZARD -> 2;
            default -> 0;
        }).orElse(target.orElse(null) instanceof RepairTarget.Component ? 1 : 0);
        if (!entity.boundTo(handle)) {
            entity.receiveDirectHits(handle, drones.weaponTarget(handle, drone.id()));
        }
        entity.sample(engine, drone, dock, pose, live.toWorld(pose), live.toWorld(UP), cell,
                tool, released, site.design(), starboard, support, part);
        if (spawn && level.addFreshEntity(entity)) {
            tracked.put(drone.id(), entity);
        }
    }

    private static BlockPos pos(BlockCell cell) {
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }
}
