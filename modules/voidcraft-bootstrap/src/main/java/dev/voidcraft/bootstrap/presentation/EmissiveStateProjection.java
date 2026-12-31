package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.power.ReactorCoreBlock;
import dev.voidcraft.adapter.fabric.repair.PowerConduitBlock;
import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.presentation.BlockAppearancePlan;
import dev.voidcraft.model.presentation.EmissiveProjectionBudget;
import dev.voidcraft.model.presentation.EmissiveProjectionBudget.CellWrite;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/**
 * Writes committed reactor-heat and conduit-load bands onto the blocks that already show them.
 *
 * <p>Issue #139. The plan comes from the thermal view and the published power view. This class
 * does not accept a client-chosen band, and it adds no packet: the block property replicates with
 * the chunk the observer already has. Writes are capped by {@link EmissiveProjectionBudget#PER_TICK}
 * per ship. A replaced block is noticed by a rotating world check, because a cached band that
 * still matches the plan would otherwise leave the new block dark. An unloaded chunk is skipped
 * so the next dirty cell can still be written. {@link #forget(ShipKey)} drops a retired ship.
 */
public final class EmissiveStateProjection {

    private static final int RECONCILE_LOOKUPS = 32;

    private final MinecraftServer server;
    private final ProjectedShips ships;
    private final Map<ShipKey, Long> fingerprint = new LinkedHashMap<>();
    /** The published layout's share of the fingerprint, kept while power is not published again. */
    private final BlockAppearancePlan.Fingerprints<ShipKey> fingerprints = new BlockAppearancePlan.Fingerprints<>();
    private final Map<ShipKey, Map<BlockCell, Integer>> presented = new LinkedHashMap<>();
    private final Map<ShipKey, Map<BlockCell, Integer>> desired = new LinkedHashMap<>();
    private final Map<ShipKey, ArrayDeque<BlockCell>> pending = new LinkedHashMap<>();
    private final Map<ShipKey, List<BlockCell>> order = new LinkedHashMap<>();
    private final Map<ShipKey, Integer> cursor = new LinkedHashMap<>();

    /**
     * @param server the running server, for the shipyard level
     * @param ships frames, so a cell is addressed in ship-local block space
     */
    public EmissiveStateProjection(MinecraftServer server, ProjectedShips ships) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
    }

    /**
     * Drops one ship's cached bands. A later incarnation with the same key starts clean.
     *
     * @param ship the retired ship
     */
    public void forget(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        fingerprint.remove(ship);
        fingerprints.forget(ship);
        presented.remove(ship);
        desired.remove(ship);
        pending.remove(ship);
        order.remove(ship);
        cursor.remove(ship);
    }

    /**
     * Projects one ship's committed appearance, up to the per-tick budget.
     *
     * @param ship the incarnation whose frame names the level
     * @param thermal the committed thermal view, empty when this tick did not solve one
     * @param published the published power view
     */
    public void project(
            ShipHandle ship, Optional<ReactorThermalView> thermal, Optional<PowerPublishedView> published) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(thermal, "thermal");
        Objects.requireNonNull(published, "published");
        if (thermal.isEmpty() || published.isEmpty()) {
            return;
        }
        ShipKey key = ship.ship();
        long nextFingerprint = fingerprints.of(key, thermal.get(), published.get());
        Map<BlockCell, Integer> have = presented.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
        if (!Long.valueOf(nextFingerprint).equals(fingerprint.get(key)) || !desired.containsKey(key)) {
            fingerprint.put(key, nextFingerprint);
            BlockAppearancePlan plan = BlockAppearancePlan.of(thermal.get(), published.get());
            Map<BlockCell, Integer> bands = new LinkedHashMap<>();
            bands.putAll(plan.conduitBands());
            bands.putAll(plan.reactorBands());
            pending.put(key, new ArrayDeque<>(
                    EmissiveProjectionBudget.changes(have, bands, Integer.MAX_VALUE)));
            List<BlockCell> cells = new ArrayList<>(bands.keySet());
            cells.sort(Comparator.comparingInt(BlockCell::x)
                    .thenComparingInt(BlockCell::y)
                    .thenComparingInt(BlockCell::z));
            order.put(key, List.copyOf(cells));
            cursor.put(key, 0);
            desired.put(key, bands);
        }
        ArrayDeque<BlockCell> queue = pending.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        if (queue.isEmpty() && cursor.getOrDefault(key, 0) == 0 && order.getOrDefault(key, List.of()).isEmpty()) {
            return;
        }
        var frameResult = ships.state().frameOf(ship);
        if (!frameResult.isAvailable()) {
            return;
        }
        ShipFrame frame = frameResult.orElseThrow();
        ServerLevel level = level(frame.dimension());
        if (level == null) {
            return;
        }
        Map<BlockCell, Integer> want = desired.get(key);
        EmissiveProjectionBudget.Drain drain = EmissiveProjectionBudget.drain(
                queue, EmissiveProjectionBudget.PER_TICK, cell -> write(level, cell, want.getOrDefault(cell, 0)));
        remember(have, want, drain.applied());
        if (!drain.blocked()) {
            reconcile(level, key, have, want, EmissiveProjectionBudget.PER_TICK - drain.applied().size());
        }
    }

    private void remember(
            Map<BlockCell, Integer> have, Map<BlockCell, Integer> want, List<BlockCell> applied) {
        for (BlockCell cell : applied) {
            if (want.containsKey(cell)) {
                have.put(cell, want.get(cell));
            } else {
                have.remove(cell);
            }
        }
    }

    /**
     * Reads a window of cells and writes any whose world band disagrees with the plan.
     * An unloaded chunk advances the window instead of stalling the cells behind it.
     */
    private void reconcile(
            ServerLevel level,
            ShipKey key,
            Map<BlockCell, Integer> have,
            Map<BlockCell, Integer> want,
            int budget) {
        List<BlockCell> cells = order.get(key);
        if (cells == null || cells.isEmpty() || budget <= 0) {
            return;
        }
        int index = cursor.getOrDefault(key, 0);
        int looked = 0;
        int spent = 0;
        int limit = Math.min(RECONCILE_LOOKUPS, cells.size());
        while (looked < limit && spent < budget) {
            BlockCell cell = cells.get(Math.floorMod(index, cells.size()));
            index++;
            looked++;
            int target = want.getOrDefault(cell, 0);
            Integer world = worldBand(level, cell);
            if (world == null || world == target) {
                continue;
            }
            CellWrite result = write(level, cell, target);
            if (result == CellWrite.FAILED) {
                break;
            }
            if (result == CellWrite.APPLIED) {
                have.put(cell, target);
                spent++;
            }
        }
        cursor.put(key, index);
    }

    /**
     * The band on the block, or null when the chunk is unloaded or the block has no heat/load
     * property. Null is not a committed band: the caller leaves the cell for a later pass.
     */
    private Integer worldBand(ServerLevel level, BlockCell cell) {
        BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            return null;
        }
        BlockState current = level.getBlockState(position);
        IntegerProperty property = propertyOf(current.getBlock());
        if (property == null) {
            return null;
        }
        return current.getValue(property);
    }

    private CellWrite write(ServerLevel level, BlockCell cell, int band) {
        BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            return CellWrite.UNLOADED;
        }
        BlockState current = level.getBlockState(position);
        IntegerProperty property = propertyOf(current.getBlock());
        if (property == null) {
            return CellWrite.APPLIED;
        }
        int clamped = Math.max(0, Math.min(3, band));
        if (current.getValue(property) == clamped) {
            return CellWrite.APPLIED;
        }
        boolean[] applied = {false};
        ships.runProjectedStateMutation(() -> applied[0] = level.setBlock(
                position, current.setValue(property, clamped), Block.UPDATE_CLIENTS));
        return applied[0] ? CellWrite.APPLIED : CellWrite.FAILED;
    }

    private static IntegerProperty propertyOf(Block block) {
        if (block instanceof ReactorCoreBlock) {
            return ReactorCoreBlock.HEAT;
        }
        if (block instanceof PowerConduitBlock) {
            return PowerConduitBlock.LOAD;
        }
        return null;
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel candidate : server.getAllLevels()) {
            var location = candidate.dimension().location();
            if (dimension.namespace().equals(location.getNamespace())
                    && dimension.path().equals(location.getPath())) {
                return candidate;
            }
        }
        return null;
    }
}
