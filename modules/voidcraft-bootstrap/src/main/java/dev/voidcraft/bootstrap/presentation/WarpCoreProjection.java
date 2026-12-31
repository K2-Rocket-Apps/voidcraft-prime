package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.warp.WarpCorePhase;
import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.State;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Writes each Transwarp and Riptide core's {@code phase} block state from the ship's committed warp state (ADR-0185),
 * so a core lights up with its drive on every client that has the chunk and no client decides it. Bounded like
 * {@link WarpCoilProjection}: a ship's cores are written when what they show changes and re-read every
 * {@link WarpCoilProjection#RECONCILE_TICKS} ticks, and at most {@link #WRITES_PER_TICK} core writes happen a tick
 * across the whole server; a ship whose writes did not all fit is tried again next tick. A write is a projected-state
 * mutation, which discovery does not mistake for a structural change.
 */
public final class WarpCoreProjection {

    /** The most core block writes the whole server gets a tick. */
    public static final int WRITES_PER_TICK = 32;

    /**
     * What a core shows.
     *
     * @param core the drive this core serves
     * @param state the drive's state
     * @param kind the drive her crew chose
     * @param way the drive this attempt actually goes by (Warp for an emergency warp that had no working core)
     * @param healthy whether the core works
     * @return the phase the core shows
     */
    public static WarpCorePhase phaseOf(Kind core, State state, Kind kind, Kind way, boolean healthy) {
        Objects.requireNonNull(core, "core");
        Objects.requireNonNull(state, "state");
        if (!healthy) {
            return WarpCorePhase.DAMAGED;
        }
        if (kind != core) {
            return WarpCorePhase.DORMANT;
        }
        if (way != core) {
            return WarpCorePhase.SELECTED;
        }
        return switch (state) {
            case VALIDATING, CHARGING, READY -> WarpCorePhase.CHARGING;
            case ENGAGING, TRANSIT, ARRIVING, DROPPING_OUT -> WarpCorePhase.ENGAGED;
            default -> WarpCorePhase.SELECTED;
        };
    }

    /** The server-wide write budget of one tick. */
    public static final class Budget {
        private int used;

        /** @return whether one more write fits this tick; taking it when it does */
        public boolean take() {
            if (used >= WRITES_PER_TICK) {
                return false;
            }
            used++;
            return true;
        }

        /** Starts the next tick's budget. */
        public void reset() {
            used = 0;
        }
    }

    private final MinecraftServer server;
    private final ProjectedShips ships;
    private final Budget budget = new Budget();
    private final Map<ShipKey, Map<BlockCell, WarpCorePhase>> shown = new HashMap<>();
    private final Map<ShipKey, Integer> since = new HashMap<>();

    /**
     * @param server the running server
     * @param ships marks changes to block appearance as projections
     */
    public WarpCoreProjection(MinecraftServer server, ProjectedShips ships) {
        this.ships = Objects.requireNonNull(ships, "ships");
        this.server = Objects.requireNonNull(server, "server");
    }

    /**
     * Projects one ship's cores.
     *
     * @param ship the ship
     * @param frame her frame, which names her level
     * @param phases what each of her intact cores shows, by its cell
     */
    public void project(ShipKey ship, ShipFrame frame, Map<BlockCell, WarpCorePhase> phases) {
        Objects.requireNonNull(phases, "phases");
        if (phases.isEmpty()) {
            // Every active ship is projected, cores or none: a ship with none leaves nothing to remember.
            return;
        }
        boolean changed = !phases.equals(shown.get(ship));
        int age = since.merge(ship, 1, Integer::sum);
        if (!changed && age < WarpCoilProjection.RECONCILE_TICKS) {
            return;
        }
        ServerLevel level = level(frame.dimension());
        if (level == null) {
            return;
        }
        for (Map.Entry<BlockCell, WarpCorePhase> core : phases.entrySet()) {
            if (!write(level, core.getKey(), core.getValue())) {
                return; // out of budget this tick: try her again next tick
            }
        }
        shown.put(ship, Map.copyOf(phases));
        since.put(ship, 0);
    }

    /** Ends a tick: the next one gets a fresh budget. */
    public void endTick() {
        budget.reset();
    }

    /** Forgets a ship; her next incarnation starts clean. */
    public void forget(ShipKey ship) {
        shown.remove(ship);
        since.remove(ship);
    }

    /** @return false only when the write was needed and the tick's budget is spent */
    private boolean write(ServerLevel level, BlockCell cell, WarpCorePhase phase) {
        BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            return true;
        }
        BlockState current = level.getBlockState(position);
        if (!current.hasProperty(WarpCorePhase.PROPERTY)) {
            return true;
        }
        BlockState target = current.setValue(WarpCorePhase.PROPERTY, phase);
        if (target == current) {
            return true;
        }
        if (!budget.take()) {
            return false;
        }
        ships.runProjectedStateMutation(() -> level.setBlock(position, target, Block.UPDATE_CLIENTS));
        return true;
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
