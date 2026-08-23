package dev.voidcraft.domain.atmosphere.fixture;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipLifecyclePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A non-gameplay in-memory block world for exercising compartment topology.
 *
 * <p>It answers the Ship API reads {@code CompartmentTopologySystem} depends on and publishes the
 * structure and lifecycle events a real adapter would, so a test drives the production path —
 * sample, classify, write — instead of reaching into the mirror. It lives in main sources for the
 * same reason {@code dev.voidcraft.domain.component.fixture} does: four modules' tests need the
 * same authoritative fixture, and copying it into each of them would let the copies drift.
 *
 * <p>It is a fixture, not a Ship API implementation. It has no chunks, no physics, and no
 * mutation transaction: {@link #commit} and {@link #commitWithoutStructureNotification} refuse,
 * because a caller that wanted to mutate blocks should be talking to a real adapter.
 */
public final class HullFixtureWorld implements ShipBlockPort, ShipLifecyclePort {

    /** Deliberately small, so the batching path is exercised by ordinary fixtures. */
    public static final long MAX_SAMPLE_CELLS = 64L;

    private final Map<ShipKey, Map<BlockCell, BlockTypeId>> blocks = new LinkedHashMap<>();
    private final Map<ShipKey, BlockRegion> extents = new LinkedHashMap<>();
    private final List<ShipStructureListener> structureListeners = new ArrayList<>();
    private final List<ShipLifecycleListener> lifecycleListeners = new ArrayList<>();
    private final List<BlockCell> nonResident = new ArrayList<>();
    private TickStamp tick = new TickStamp(1L);
    private long nextPlan = 1L;

    /** The fixture's current tick. */
    public TickStamp tick() {
        return tick;
    }

    /** Advance the fixture's tick by one. */
    public void advanceTick() {
        tick = tick.next();
    }

    /** Declare the ship-local box an index build starts from. */
    public void setExtent(ShipKey ship, BlockRegion extent) {
        extents.put(ship, extent);
    }

    /** Make one cell unreadable, as an unloaded chunk would. */
    public void makeNonResident(BlockCell cell) {
        nonResident.add(cell);
    }

    /** Make every cell readable again. */
    public void clearNonResident() {
        nonResident.clear();
    }

    /** Place a block without publishing an event, for building a fixture before the first tick. */
    public void place(ShipKey ship, BlockCell cell, BlockTypeId type) {
        blocks.computeIfAbsent(ship, unused -> new LinkedHashMap<>()).put(cell, type);
    }

    /** Place the shell of a box, leaving the interior empty. */
    public void placeBox(ShipKey ship, BlockCell min, int sx, int sy, int sz, BlockTypeId type) {
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    boolean shell = x == 0 || x == sx - 1 || y == 0 || y == sy - 1
                            || z == 0 || z == sz - 1;
                    if (shell) {
                        place(ship, min.offset(x, y, z), type);
                    }
                }
            }
        }
    }

    /** An authored world edit: the block changes and a P2 structure event is published. */
    public void authoredEdit(ShipHandle ship, BlockCell cell, BlockTypeId type) {
        Map<BlockCell, BlockTypeId> ship_ = blocks.computeIfAbsent(
                ship.ship(), unused -> new LinkedHashMap<>());
        boolean had = ship_.containsKey(cell);
        if (BlockTypeId.AIR.equals(type)) {
            ship_.remove(cell);
        } else {
            ship_.put(cell, type);
        }
        StructureChangeKind kind;
        if (BlockTypeId.AIR.equals(type)) {
            kind = StructureChangeKind.BLOCKS_REMOVED;
        } else {
            kind = had ? StructureChangeKind.BLOCKS_REPLACED : StructureChangeKind.BLOCKS_ADDED;
        }
        publish(new ShipStructureChange(
                ship, BlockRegion.of(cell), kind, tick, Optional.empty()));
    }

    /** A Voidcraft commit: the blocks change and a P8 structure event names its plan. */
    public void committedEdit(ShipHandle ship, List<BlockMutation> mutations) {
        Map<BlockCell, BlockTypeId> ship_ = blocks.computeIfAbsent(
                ship.ship(), unused -> new LinkedHashMap<>());
        BlockCell min = null;
        BlockCell max = null;
        for (BlockMutation mutation : mutations) {
            if (mutation instanceof BlockMutation.RemoveBlock removed) {
                ship_.remove(removed.cell());
            } else if (mutation instanceof BlockMutation.SetBlock set) {
                ship_.put(set.cell(), set.type());
            }
            min = min == null ? mutation.cell() : minOf(min, mutation.cell());
            max = max == null ? mutation.cell() : maxOf(max, mutation.cell());
        }
        if (min == null) {
            return;
        }
        publish(new ShipStructureChange(
                ship,
                BlockRegion.between(min, max),
                StructureChangeKind.BLOCKS_MIXED,
                tick,
                Optional.of(new PlanId(nextPlan++))));
    }

    /** Silent block changes, as a damage commit that suppresses its structure event makes. */
    public void silentEdit(ShipKey ship, List<BlockMutation> mutations) {
        Map<BlockCell, BlockTypeId> ship_ =
                blocks.computeIfAbsent(ship, unused -> new LinkedHashMap<>());
        for (BlockMutation mutation : mutations) {
            if (mutation instanceof BlockMutation.RemoveBlock removed) {
                ship_.remove(removed.cell());
            } else if (mutation instanceof BlockMutation.SetBlock set) {
                ship_.put(set.cell(), set.type());
            }
        }
    }

    /** Publish one structure change to every subscriber. */
    public void publish(ShipStructureChange change) {
        for (ShipStructureListener listener : List.copyOf(structureListeners)) {
            listener.onStructureChanged(change);
        }
    }

    /** Publish one lifecycle transition to every subscriber. */
    public void publish(ShipLifecycleTransition transition) {
        for (ShipLifecycleListener listener : List.copyOf(lifecycleListeners)) {
            listener.onLifecycleTransition(transition);
        }
    }

    @Override
    public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
        BlockRegion extent = extents.get(ship.ship());
        if (extent == null) {
            return ShipResult.unavailable(FaultCode.SHIP_UNKNOWN);
        }
        return ShipResult.of(extent);
    }

    @Override
    public long maxSampleRegionCells() {
        return MAX_SAMPLE_CELLS;
    }

    @Override
    public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
        if (nonResident.contains(cell)) {
            return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
        }
        return ShipResult.of(sampleAt(ship.ship(), cell));
    }

    @Override
    public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
        if (region.cellCount() > MAX_SAMPLE_CELLS) {
            return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
        }
        List<BlockSample> samples = new ArrayList<>();
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int y = region.min().y(); y <= region.max().y(); y++) {
                for (int z = region.min().z(); z <= region.max().z(); z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    if (nonResident.contains(cell)) {
                        return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
                    }
                    samples.add(sampleAt(ship.ship(), cell));
                }
            }
        }
        return ShipResult.of(samples);
    }

    @Override
    public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
        return ShipResult.unavailable(FaultCode.ADAPTER_CONTRACT_BROKEN);
    }

    @Override
    public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
        return ShipResult.unavailable(FaultCode.ADAPTER_CONTRACT_BROKEN);
    }

    @Override
    public void addStructureListener(ShipStructureListener listener) {
        structureListeners.add(listener);
    }

    @Override
    public void addLifecycleListener(ShipLifecycleListener listener) {
        lifecycleListeners.add(listener);
    }

    private BlockSample sampleAt(ShipKey ship, BlockCell cell) {
        BlockTypeId type = blocks.getOrDefault(ship, Map.of()).get(cell);
        return type == null ? BlockSample.empty(cell) : new BlockSample(cell, type, true);
    }

    private static BlockCell minOf(BlockCell a, BlockCell b) {
        return new BlockCell(
                Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()));
    }

    private static BlockCell maxOf(BlockCell a, BlockCell b) {
        return new BlockCell(
                Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
    }
}
