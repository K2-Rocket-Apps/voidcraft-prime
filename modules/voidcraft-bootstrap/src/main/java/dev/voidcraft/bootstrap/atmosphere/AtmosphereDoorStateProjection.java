package dev.voidcraft.bootstrap.atmosphere;

import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.domain.atmosphere.AirlockExtension;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.adapter.fabric.audio.ShipCuePacket;
import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereDoorBlock;
import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereRegistrations;
import dev.voidcraft.adapter.fabric.drone.RepairDroneRegistrations;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Projects committed door component state into the registered block's client-visible open flag.
 *
 * <p>The block property is deliberately not a second command path. Discovery authors a closed
 * component, station commands mutate the authoritative door extension, and this projection mirrors that
 * committed result. It is dirty-ship driven by component and lifecycle events, so unchanged
 * ships do not incur a whole-ship scan on every tick. A door remains one block: topology's
 * aperture area is therefore one cell, exactly the area used by the existing door mirror.
 */
public final class AtmosphereDoorStateProjection implements ComponentListener {

    private final MinecraftServer server;
    private final ProjectedShips ships;
    private final ComponentRegistry registry;
    private java.util.function.BiConsumer<ShipHandle, BlockCell> collisionChanged = (ship, cell) -> {};
    private final AtmosphereDoorProjectionQueue queue = new AtmosphereDoorProjectionQueue();
    /**
     * Ships one of whose airlock controllers changed since the last sync, and each controller's last seen phase.
     * A ship is read only when a controller's own component event marked it, never every tick.
     */
    private final java.util.Set<ShipKey> airlockChanged = new java.util.LinkedHashSet<>();
    private final Map<ShipKey,
            Map<ComponentKey, AirlockPhase>> airlockPhases =
                    new java.util.HashMap<>();

    public AtmosphereDoorStateProjection(
            MinecraftServer server, ProjectedShips ships, ComponentRegistry registry) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /** Collision-only listeners run after a successful projection, without re-authoring atmosphere topology. */
    public void onCollisionChanged(java.util.function.BiConsumer<ShipHandle, BlockCell> observer) {
        collisionChanged = Objects.requireNonNull(observer, "observer");
    }

    /** Marks the incarnation for a bounded re-projection after lifecycle reconciliation. */
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        queue.onLifecycleTransition(transition);
    }

    @Override
    public void onComponentEvent(ComponentEvent event) {
        queue.onComponentEvent(event);
        ComponentRecord record =
                event instanceof ComponentEvent.Registered registered ? registered.record()
                : event instanceof ComponentEvent.Updated updated ? updated.after()
                : event instanceof ComponentEvent.Removed removed ? removed.record()
                : null;
        if (record != null && AtmosphereTypes.AIRLOCK_CONTROLLER.equals(record.typeId())) {
            airlockChanged.add(record.ship());
            // The phase it changed from is what the next sync compares with, so a ship's first cycle after it
            // loads is heard like any other.
            if (event instanceof ComponentEvent.Updated updated) {
                updated.before().extension()
                        .filter(AirlockExtension.class::isInstance)
                        .ifPresent(extension -> airlockPhases
                                .computeIfAbsent(record.ship(), unused -> new java.util.HashMap<>())
                                .putIfAbsent(record.key(),
                                        ((AirlockExtension) extension).phase()));
            }
        }
    }

    /**
     * Reconciles only ships dirtied by a committed door event or lifecycle transition.
     *
     * @param activeShips active handles after lifecycle reconciliation
     */
    public void sync(Set<ShipHandle> activeShips) {
        Objects.requireNonNull(activeShips, "activeShips");
        if (queue.isEmpty() && airlockChanged.isEmpty()) {
            return;
        }
        Map<DimensionKey, ServerLevel> levels = new java.util.LinkedHashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            levels.put(dimensionKeyOf(level), level);
        }
        if (!airlockChanged.isEmpty()) {
            for (ShipHandle handle : List.copyOf(activeShips)) {
                if (!airlockChanged.contains(handle.ship())) {
                    continue;
                }
                var frame = ships.state().frameOf(handle);
                ServerLevel level = frame.isAvailable() ? levels.get(frame.orElseThrow().dimension()) : null;
                if (level != null) {
                    announceAirlocks(handle, level);
                }
            }
            // A ship that is not active has no listeners to tell; its controllers are read afresh when it is.
            airlockPhases.keySet().removeIf(
                    ship -> activeShips.stream().noneMatch(handle -> handle.ship().equals(ship)));
            airlockChanged.clear();
        }
        if (queue.isEmpty()) {
            return;
        }
        for (ShipHandle handle : List.copyOf(activeShips)) {
            if (!queue.tracks(handle.ship())) {
                continue;
            }
            if (projectShip(handle, levels)) {
                queue.complete(handle.ship());
            }
        }
    }

    private boolean projectShip(
            ShipHandle handle, Map<DimensionKey, ServerLevel> levels) {
        var frameResult = ships.state().frameOf(handle);
        if (!frameResult.isAvailable()) {
            return false;
        }
        ShipFrame frame = frameResult.orElseThrow();
        ServerLevel level = levels.get(frame.dimension());
        if (level == null) {
            return false;
        }
        Map<BlockCell, Boolean> targets = queue.targets(
                handle.ship(), registry.byCapability(handle.ship(), AtmosphereTypes.DOOR_CONTROLLABLE));
        for (Map.Entry<BlockCell, Boolean> target : targets.entrySet()) {
            if (!project(handle, level, target.getKey(), target.getValue())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Tells nearby clients about each airlock controller that has just begun to equalise.
     *
     * <p>The phase is the airlock system's own committed state, read here because the controller's component event
     * said it changed. A controller is announced when its phase becomes {@code EQUALISING} from anything else: the
     * start of a cycle from a parked lock, and the turn-round when the other side is asked for. Nothing here
     * decides or changes a phase.
     */
    private void announceAirlocks(ShipHandle handle, ServerLevel level) {
        Map<ComponentKey, AirlockPhase> before =
                airlockPhases.getOrDefault(handle.ship(), Map.of());
        Map<ComponentKey, AirlockPhase> now =
                new java.util.HashMap<>();
        for (var controller : registry.byCapability(handle.ship(), AtmosphereTypes.AIRLOCK_CONTROL)) {
            var phase = controller.extension()
                    .filter(AirlockExtension.class::isInstance)
                    .map(extension -> ((AirlockExtension) extension).phase())
                    .orElse(null);
            if (phase == null) {
                continue;
            }
            now.put(controller.key(), phase);
            // A controller first seen (a ship just loaded, a lock just built) is not a cycle starting.
            if (phase == AirlockPhase.EQUALISING
                    && before.containsKey(controller.key()) && before.get(controller.key()) != phase) {
                BlockCell cell = controller.placement().cell();
                ShipCuePacket.broadcast(level, new BlockPos(cell.x(), cell.y(), cell.z()),
                        ShipCuePacket.Kind.AIRLOCK_EQUALISING);
            }
        }
        if (now.isEmpty()) {
            airlockPhases.remove(handle.ship());
        } else {
            airlockPhases.put(handle.ship(), now);
        }
    }

    private boolean project(ShipHandle handle, ServerLevel level, BlockCell cell, boolean open) {
        // The Ship API's BlockCell is the shipyard cell exposed by the adapter. This is the
        // explicit ship-local/block-space boundary: the projection never converts through the
        // ship's render or physics transform to address a Minecraft block.
        BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            return false;
        }
        BlockState current = level.getBlockState(position);
        if (!(current.getBlock() == AtmosphereRegistrations.PRESSURE_DOOR_BLOCK
                || current.getBlock() == RepairDroneRegistrations.BAY_LEAF_BLOCK
                || current.getBlock() == AtmosphereRegistrations.BLAST_DOOR_BLOCK)) {
            return true;
        }
        if (current.getValue(AtmosphereDoorBlock.OPEN) == open) {
            return true;
        }
        boolean[] applied = {false};
        ships.runProjectedStateMutation(() -> applied[0] = level.setBlock(
                position,
                current.setValue(AtmosphereDoorBlock.OPEN, open),
                Block.UPDATE_CLIENTS));
        if (applied[0]) {
            collisionChanged.accept(handle, cell);
        }
        if (applied[0] && current.getBlock() != RepairDroneRegistrations.BAY_LEAF_BLOCK) {
            // What the crew hear is the door the server moved, at the door: the client picks the sound.
            ShipCuePacket.broadcast(level, position,
                    open ? ShipCuePacket.Kind.DOOR_OPENED : ShipCuePacket.Kind.DOOR_CLOSED);
        }
        return applied[0];
    }

    private static DimensionKey dimensionKeyOf(ServerLevel level) {
        var location = level.dimension().location();
        return new DimensionKey(location.getNamespace(), location.getPath());
    }
}
