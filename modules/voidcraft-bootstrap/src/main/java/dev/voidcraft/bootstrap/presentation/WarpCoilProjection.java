package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.warp.WarpCoilGlow;
import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Writes each warp coil's {@code glow} and {@code charge} block states from the ship's committed warp state (Issue #43,
 * ADR-0171 D9), so the nacelles fill with light as the field charges, burn white-blue at warp and fade orange as they
 * vent, on every client that has the chunk, and no client decides it. Bounded: a ship's coils are written when her look
 * changes and re-read every {@link #RECONCILE_TICKS} ticks (a coil placed again in the same cell starts dark until
 * then), at most {@link #WRITES_PER_TICK} writes a ship a tick. A write is a projected-state mutation, which discovery
 * does not mistake for a structural change.
 */
public final class WarpCoilProjection {

    /** The most block writes one ship gets a tick. */
    public static final int WRITES_PER_TICK = 16;
    /** Ticks between re-reads of a ship's coils. */
    public static final int RECONCILE_TICKS = 40;

    /**
     * How a ship's coils look.
     *
     * @param glow the glow every healthy coil shows
     * @param charge the field's quarters, 0 to 4
     */
    public record Look(WarpCoilGlow glow, int charge) {
        public Look {
            Objects.requireNonNull(glow, "glow");
            if (charge < 0 || charge > 4) {
                throw new IllegalArgumentException("charge is 0 to 4 quarters");
            }
        }
    }

    private final MinecraftServer server;
    private final ProjectedShips ships;
    private final Map<ShipKey, Look> shown = new HashMap<>();
    private final Map<ShipKey, Integer> since = new HashMap<>();

    /**
     * @param server the running server
     * @param ships frames, so a cell is addressed in the ship's own level
     */
    public WarpCoilProjection(MinecraftServer server, ProjectedShips ships) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
    }

    /**
     * Projects one ship's coils.
     *
     * @param ship the ship
     * @param frame her frame, which names her level
     * @param healthy her healthy coils' cells
     * @param faulted her damaged coils' cells, which flicker red whatever the drive is doing
     * @param look how a healthy coil looks now
     */
    public void project(ShipKey ship, ShipFrame frame, List<BlockCell> healthy, List<BlockCell> faulted, Look look) {
        Objects.requireNonNull(look, "look");
        boolean changed = !look.equals(shown.get(ship));
        int age = since.merge(ship, 1, Integer::sum);
        if (!changed && age < RECONCILE_TICKS) {
            return;
        }
        ServerLevel level = level(frame.dimension());
        if (level == null) {
            return;
        }
        int writes = 0;
        for (BlockCell cell : healthy) {
            if (writes >= WRITES_PER_TICK) {
                return;
            }
            writes += write(level, cell, look) ? 1 : 0;
        }
        for (BlockCell cell : faulted) {
            if (writes >= WRITES_PER_TICK) {
                return;
            }
            writes += write(level, cell, new Look(WarpCoilGlow.FAULT, look.charge())) ? 1 : 0;
        }
        shown.put(ship, look);
        since.put(ship, 0);
    }

    /** Forgets a ship; her next incarnation starts clean. */
    public void forget(ShipKey ship) {
        shown.remove(ship);
        since.remove(ship);
    }

    private boolean write(ServerLevel level, BlockCell cell, Look look) {
        BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            return false;
        }
        BlockState current = level.getBlockState(position);
        if (!current.hasProperty(WarpCoilGlow.PROPERTY) || !current.hasProperty(WarpCoilGlow.CHARGE)) {
            return false;
        }
        BlockState target = current.setValue(WarpCoilGlow.PROPERTY, look.glow())
                .setValue(WarpCoilGlow.CHARGE, look.charge());
        if (target == current) {
            return false;
        }
        boolean[] applied = {false};
        ships.runProjectedStateMutation(() -> applied[0] = level.setBlock(position, target,
                Block.UPDATE_CLIENTS));
        return applied[0];
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel candidate : server.getAllLevels()) {
            var location = candidate.dimension().location();
            if (dimension.namespace().equals(location.getNamespace()) && dimension.path().equals(location.getPath())) {
                return candidate;
            }
        }
        return null;
    }
}
