package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.transporter.BeaconSignal;
import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.domain.transporter.TransportBeacons;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Writes each transport beacon's look onto its {@code signal} block state from its cell and damage (plan section 5.9,
 * ADR-0152 Amendment 23), so it replicates with the chunk and no client decides it. Every {@link #INTERVAL_TICKS}, at
 * most {@link #WRITES_PER_PASS} writes, and never into a chunk that is not loaded. A ship beacon's write is a
 * projected-state mutation, which discovery does not mistake for a structural change.
 */
public final class BeaconSignalProjection {

    /** How often the looks are reconciled, ticks. */
    public static final int INTERVAL_TICKS = 10;
    /** The most block writes a pass. */
    public static final int WRITES_PER_PASS = 16;

    private final MinecraftServer server;
    private final ProjectedShips ships;

    /**
     * @param server the server
     * @param ships the ships, for a ship beacon's frame
     */
    public BeaconSignalProjection(MinecraftServer server, ProjectedShips ships) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
    }

    /**
     * @param beacons every beacon
     * @param tick the server tick
     */
    public void tick(TransportBeacons beacons, long tick) {
        if (tick % INTERVAL_TICKS != 0) {
            return;
        }
        List<dev.voidcraft.model.ship.ShipKey> active = new ArrayList<>();
        java.util.Map<dev.voidcraft.model.ship.ShipKey, ShipHandle> handles = new java.util.HashMap<>();
        for (ShipHandle handle : ships.directory().activeShips()) {
            active.add(handle.ship());
            handles.put(handle.ship(), handle);
        }
        int writes = 0;
        for (TransportBeacons.Beacon beacon : beacons.all(active)) {
            if (writes >= WRITES_PER_PASS) {
                break;
            }
            ServerLevel level;
            boolean onShip = beacon.ship().isPresent();
            if (onShip) {
                var frame = ships.state().frameOf(handles.get(beacon.ship().orElseThrow()));
                if (!frame.isAvailable()) {
                    continue;
                }
                level = level(frame.orElseThrow().dimension());
            } else {
                level = level(beacon.dimension().orElseThrow());
            }
            if (level == null) {
                continue;
            }
            BlockPos pos = new BlockPos(beacon.cell().x(), beacon.cell().y(), beacon.cell().z());
            if (!level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                continue;
            }
            BlockState current = level.getBlockState(pos);
            if (!current.hasProperty(BeaconSignal.PROPERTY)) {
                continue;
            }
            BlockState target = current.setValue(BeaconSignal.PROPERTY, BeaconSignal.of(beacon.state()));
            if (target == current) {
                continue;
            }
            writes++;
            if (onShip) {
                ships.runProjectedStateMutation(() -> level.setBlock(pos, target, Block.UPDATE_CLIENTS));
            } else {
                level.setBlock(pos, target, Block.UPDATE_CLIENTS);
            }
        }
    }

    private ServerLevel level(DimensionKey dimension) {
        return server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path())));
    }
}
