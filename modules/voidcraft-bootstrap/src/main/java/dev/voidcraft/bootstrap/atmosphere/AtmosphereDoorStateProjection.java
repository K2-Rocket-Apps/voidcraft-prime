package dev.voidcraft.bootstrap.atmosphere;

import dev.voidcraft.adapter.fabric.audio.ShipCuePacket;
import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereDoorBlock;
import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereRegistrations;
import dev.voidcraft.adapter.vs.VsShipAdapter;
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
    private final VsShipAdapter ships;
    private final ComponentRegistry registry;
    private final AtmosphereDoorProjectionQueue queue = new AtmosphereDoorProjectionQueue();
    /** Airlock controllers already announced as equalising, so one cycle sounds its pump once. */
    private final java.util.Set<dev.voidcraft.model.component.ComponentKey> equalising = new java.util.HashSet<>();
    private boolean doorMoved;

    public AtmosphereDoorStateProjection(
            MinecraftServer server, VsShipAdapter ships, ComponentRegistry registry) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /** Marks the incarnation for a bounded re-projection after lifecycle reconciliation. */
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        queue.onLifecycleTransition(transition);
    }

    @Override
    public void onComponentEvent(dev.voidcraft.model.component.ComponentEvent event) {
        queue.onComponentEvent(event);
    }

    /**
     * Reconciles only ships dirtied by a committed door event or lifecycle transition.
     *
     * @param activeShips active handles after lifecycle reconciliation
     */
    public void sync(Set<ShipHandle> activeShips) {
        Objects.requireNonNull(activeShips, "activeShips");
        if (queue.isEmpty()) {
            return;
        }
        Map<DimensionKey, ServerLevel> levels = new java.util.LinkedHashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            levels.put(dimensionKeyOf(level), level);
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
        doorMoved = false;
        for (Map.Entry<BlockCell, Boolean> target : targets.entrySet()) {
            if (!project(level, target.getKey(), target.getValue())) {
                return false;
            }
        }
        if (doorMoved) {
            announceAirlocks(handle, level);
        }
        return true;
    }

    /**
     * Tells nearby clients which of this ship's airlocks are equalising, once a cycle.
     *
     * <p>It is read only when one of her doors has just moved, which is when a cycle starts: the controller is
     * already equalising when it shuts its far door. The phase is the airlock system's own committed state, and
     * nothing here decides or changes it.
     */
    private void announceAirlocks(ShipHandle handle, ServerLevel level) {
        for (var controller : registry.byCapability(handle.ship(), AtmosphereTypes.AIRLOCK_CONTROL)) {
            boolean pumping = controller.extension()
                    .filter(dev.voidcraft.domain.atmosphere.AirlockExtension.class::isInstance)
                    .map(extension -> ((dev.voidcraft.domain.atmosphere.AirlockExtension) extension).phase()
                            == dev.voidcraft.model.atmosphere.AirlockPhase.EQUALISING)
                    .orElse(false);
            if (!pumping) {
                equalising.remove(controller.key());
            } else if (equalising.add(controller.key())) {
                BlockCell cell = controller.placement().cell();
                ShipCuePacket.broadcast(level, new BlockPos(cell.x(), cell.y(), cell.z()),
                        ShipCuePacket.Kind.AIRLOCK_EQUALISING);
            }
        }
    }

    private boolean project(ServerLevel level, BlockCell cell, boolean open) {
        // The Ship API's BlockCell is the shipyard cell exposed by the adapter. This is the
        // explicit ship-local/block-space boundary: the projection never converts through the
        // ship's render or physics transform to address a Minecraft block.
        BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            return false;
        }
        BlockState current = level.getBlockState(position);
        if (!(current.getBlock() == AtmosphereRegistrations.PRESSURE_DOOR_BLOCK
                || current.getBlock() == AtmosphereRegistrations.BLAST_DOOR_BLOCK)) {
            return true;
        }
        if (current.getValue(AtmosphereDoorBlock.OPEN) == open) {
            return true;
        }
        boolean[] applied = {false};
        VsShipAdapter.runProjectedStateMutation(() -> applied[0] = level.setBlock(
                position,
                current.setValue(AtmosphereDoorBlock.OPEN, open),
                Block.UPDATE_CLIENTS));
        if (applied[0]) {
            doorMoved = true;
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
