package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * Writes one {@code phase} block state onto a ship's blocks from server state (ADR-0185's drive cores, ADR-0186's warp
 * scanners), so each block shows it on every client that has the chunk and no client decides it. Bounded like
 * {@link WarpCoilProjection}: a ship's blocks are written when what they show changes and re-read every
 * {@link WarpCoilProjection#RECONCILE_TICKS} calls, and at most {@link #WRITES_PER_TICK} writes happen a tick for each
 * projection across the whole server; a ship whose writes did not all fit is tried again next time. A write is a
 * projected-state mutation, which discovery does not mistake for a structural change.
 *
 * @param <P> the phase
 */
public class BlockPhaseProjection<P extends Enum<P> & StringRepresentable> {

    /** The most block writes one projection gets a tick across the whole server. */
    public static final int WRITES_PER_TICK = 32;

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
    private final EnumProperty<P> property;
    private final Budget budget = new Budget();
    private final Map<ShipKey, Map<BlockCell, P>> shown = new HashMap<>();
    private final Map<ShipKey, Integer> since = new HashMap<>();

    /**
     * @param server the running server
     * @param ships marks changes to block appearance as projections
     * @param property the block-state property written
     */
    protected BlockPhaseProjection(MinecraftServer server, ProjectedShips ships, EnumProperty<P> property) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.property = Objects.requireNonNull(property, "property");
    }

    /**
     * Projects one ship's blocks.
     *
     * @param ship the ship
     * @param frame her frame, which names her level
     * @param phases what each of her blocks shows, by its cell
     */
    public void project(ShipKey ship, ShipFrame frame, Map<BlockCell, P> phases) {
        Objects.requireNonNull(phases, "phases");
        if (phases.isEmpty()) {
            // Every active ship is projected, blocks or none: a ship with none leaves nothing to remember.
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
        for (Map.Entry<BlockCell, P> block : phases.entrySet()) {
            if (!write(level, block.getKey(), block.getValue())) {
                return; // out of budget this tick: try her again next time
            }
        }
        shown.put(ship, Map.copyOf(phases));
        since.put(ship, 0);
    }

    /** Ends a tick: the next one gets a fresh budget. */
    public void endTick() {
        budget.reset();
    }

    /**
     * Forgets every ship but these.
     *
     * @param live the ships still projected
     */
    public void retain(java.util.Set<ShipKey> live) {
        Objects.requireNonNull(live, "live");
        shown.keySet().retainAll(live);
        since.keySet().retainAll(live);
    }

    /** Forgets a ship; her next incarnation starts clean. */
    public void forget(ShipKey ship) {
        shown.remove(ship);
        since.remove(ship);
    }

    /** @return false only when the write was needed and the tick's budget is spent */
    private boolean write(ServerLevel level, BlockCell cell, P phase) {
        BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            return true;
        }
        BlockState current = level.getBlockState(position);
        if (!current.hasProperty(property)) {
            return true;
        }
        BlockState target = current.setValue(property, phase);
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
