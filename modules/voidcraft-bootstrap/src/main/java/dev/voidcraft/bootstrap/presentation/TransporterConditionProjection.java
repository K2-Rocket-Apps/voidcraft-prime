package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.transporter.TransporterCondition;
import dev.voidcraft.adapter.fabric.transporter.TransporterMotion;
import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.domain.transporter.TransportOperations.PartLook;
import dev.voidcraft.domain.transporter.TransportOperations.PartMotion;
import dev.voidcraft.domain.transporter.TransporterSystem.PartCondition;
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
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Writes each transporter block's look (ADR-0152) onto its {@code condition} block state from the committed
 * installation state {@code TransporterSystem.appearanceOf} derives, and a core's, pad's and emitter's
 * {@code motion} and a core's {@code charge} from its installation's stage (Amendment 17), so they replicate with the
 * chunk an observer already has and no client decides them. The write also gives a block placed before those parts
 * had block entities the one its renderer animates.
 *
 * <p>Bounded like {@link EmissiveStateProjection}: at most {@link #WRITES_PER_TICK} block writes a ship a tick, cells
 * whose look changed first, then a rotating window of {@link #RECONCILE_LOOKUPS} reads that repairs a block replaced
 * in place (a fresh block is dark until this reaches it). A write is a projected-state mutation, which discovery does
 * not mistake for a structural change.
 */
public final class TransporterConditionProjection {

    /** The most block writes one ship gets a tick. */
    public static final int WRITES_PER_TICK = 16;

    /** The most cells one ship's reconcile window reads a tick. */
    public static final int RECONCILE_LOOKUPS = 8;

    private final MinecraftServer server;
    private final ProjectedShips ships;
    private final Map<ShipKey, Map<BlockCell, PartLook>> desired = new LinkedHashMap<>();
    private final Map<ShipKey, ArrayDeque<BlockCell>> pending = new LinkedHashMap<>();
    private final Map<ShipKey, List<BlockCell>> order = new LinkedHashMap<>();
    private final Map<ShipKey, Integer> cursor = new LinkedHashMap<>();

    /**
     * @param server the running server, for the shipyard level
     * @param ships frames, so a cell is addressed in the ship's own level
     */
    public TransporterConditionProjection(MinecraftServer server, ProjectedShips ships) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
    }

    /**
     * Projects one ship's transporter looks, up to the per-tick budget.
     *
     * @param ship the incarnation whose frame names the level
     * @param looks every transporter block's look, from the system's last step
     */
    public void project(ShipHandle ship, Map<BlockCell, PartLook> looks) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(looks, "looks");
        ShipKey key = ship.ship();
        Map<BlockCell, PartLook> before = desired.getOrDefault(key, Map.of());
        if (!looks.equals(before)) {
            ArrayDeque<BlockCell> queue = pending.computeIfAbsent(key, ignored -> new ArrayDeque<>());
            for (Map.Entry<BlockCell, PartLook> look : looks.entrySet()) {
                if (!look.getValue().equals(before.get(look.getKey())) && !queue.contains(look.getKey())) {
                    queue.add(look.getKey());
                }
            }
            List<BlockCell> cells = new ArrayList<>(looks.keySet());
            cells.sort(Comparator.comparingInt(BlockCell::x).thenComparingInt(BlockCell::y)
                    .thenComparingInt(BlockCell::z));
            order.put(key, List.copyOf(cells));
            desired.put(key, Map.copyOf(looks));
        }
        if (looks.isEmpty()) {
            forget(key);
            return;
        }
        var frame = ships.state().frameOf(ship);
        if (!frame.isAvailable()) {
            return;
        }
        ServerLevel level = level(frame.orElseThrow());
        if (level == null) {
            return;
        }
        Map<BlockCell, PartLook> want = desired.get(key);
        int writes = 0;
        ArrayDeque<BlockCell> queue = pending.getOrDefault(key, new ArrayDeque<>());
        while (!queue.isEmpty() && writes < WRITES_PER_TICK) {
            BlockCell cell = queue.peek();
            PartLook look = want.get(cell);
            Write result = look == null ? Write.UNCHANGED : write(level, cell, look);
            if (result == Write.UNLOADED || result == Write.FAILED) {
                break;
            }
            queue.poll();
            if (result == Write.WRITTEN) {
                writes++;
            }
        }
        reconcile(level, key, want, WRITES_PER_TICK - writes);
    }

    /**
     * Drops one ship's bookkeeping. A later incarnation with the same key starts clean.
     *
     * @param ship the retired ship, or one with no transporter left
     */
    public void forget(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        desired.remove(ship);
        pending.remove(ship);
        order.remove(ship);
        cursor.remove(ship);
    }

    private void reconcile(ServerLevel level, ShipKey key, Map<BlockCell, PartLook> want, int budget) {
        List<BlockCell> cells = order.getOrDefault(key, List.of());
        if (cells.isEmpty() || budget <= 0) {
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
            Write result = write(level, cell, want.get(cell));
            if (result == Write.FAILED) {
                break;
            }
            if (result == Write.WRITTEN) {
                spent++;
            }
        }
        cursor.put(key, Math.floorMod(index, cells.size()));
    }

    private Write write(ServerLevel level, BlockCell cell, PartLook look) {
        BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) {
            return Write.UNLOADED;
        }
        BlockState current = level.getBlockState(position);
        if (!current.hasProperty(TransporterCondition.PROPERTY)) {
            return Write.UNCHANGED;
        }
        BlockState target = stateOf(current, look);
        if (target == current) {
            return Write.UNCHANGED;
        }
        boolean[] applied = {false};
        ships.runProjectedStateMutation(() -> applied[0] = level.setBlock(position, target,
                Block.UPDATE_CLIENTS));
        return applied[0] ? Write.WRITTEN : Write.FAILED;
    }

    /**
     * @param current a transporter block's state now
     * @param look the domain's look and motion
     * @return the state that shows it; {@code current} itself when nothing changes. A property the block does not
     *     carry is left alone: only a core has a charge, and a buffer or an inhibitor no motion that ever changes
     */
    static BlockState stateOf(BlockState current, PartLook look) {
        BlockState next = current.setValue(TransporterCondition.PROPERTY, conditionOf(look.condition()));
        if (next.hasProperty(TransporterMotion.PROPERTY)) {
            next = next.setValue(TransporterMotion.PROPERTY, motionOf(look.motion()));
        }
        if (next.hasProperty(TransporterMotion.CHARGE)) {
            next = next.setValue(TransporterMotion.CHARGE, look.charge());
        }
        return next;
    }

    /**
     * @param motion the domain's motion
     * @return the block state value that shows it
     */
    static TransporterMotion motionOf(PartMotion motion) {
        return switch (java.util.Objects.requireNonNull(motion, "motion")) {
            case IDLE -> TransporterMotion.IDLE;
            case CHARGING -> TransporterMotion.CHARGING;
            case BEAMING -> TransporterMotion.BEAMING;
            case SETTLING -> TransporterMotion.SETTLING;
            case TARGETED -> TransporterMotion.TARGETED;
            case OBSTRUCTED -> TransporterMotion.OBSTRUCTED;
            case SCANNING -> TransporterMotion.SCANNING;
        };
    }

    /**
     * @param look the domain's look
     * @return the block state that shows it
     */
    static TransporterCondition conditionOf(PartCondition look) {
        return switch (Objects.requireNonNull(look, "look")) {
            case ACTIVE -> TransporterCondition.ACTIVE;
            case DAMAGED -> TransporterCondition.DAMAGED;
            case OFFLINE -> TransporterCondition.OFFLINE;
        };
    }

    private ServerLevel level(ShipFrame frame) {
        DimensionKey dimension = frame.dimension();
        for (ServerLevel candidate : server.getAllLevels()) {
            var location = candidate.dimension().location();
            if (dimension.namespace().equals(location.getNamespace())
                    && dimension.path().equals(location.getPath())) {
                return candidate;
            }
        }
        return null;
    }

    private enum Write {
        WRITTEN,
        UNCHANGED,
        UNLOADED,
        FAILED
    }
}
