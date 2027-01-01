package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A minimal in-memory {@link ShipBlockPort} for {@link WeaponRaycastGoldenTest}: one ship, an
 * explicit set of solid cells, no persistence or mutation. Mirrors the {@code Blocks} inner class
 * of {@code dev.voidcraft.domain.ship.ScenarioShipApi} (package-private there, so not reusable
 * across packages) and {@code dev.voidcraft.domain.damage.DamageFixture}'s own small per-package
 * fixture, rather than reaching into {@code voidcraft-adapter-fake}, which depends on this module
 * and cannot be a test dependency of it.
 */
final class WeaponRaycastFixture implements ShipBlockPort {

    static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    private final ShipHandle handle = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
    private final Map<BlockCell, BlockTypeId> solidCells = new HashMap<>();

    ShipHandle ship() {
        return handle;
    }

    int solidCount() {
        return solidCells.size();
    }

    void placeSolid(BlockCell cell) {
        place(cell, STONE);
    }

    /** Puts a block in a cell. As the Ship API does, the sample calls every block that is not air solid. */
    void place(BlockCell cell, BlockTypeId type) {
        solidCells.put(cell, type);
    }

    private final java.util.Set<BlockCell> unreadable = new java.util.HashSet<>();

    /** A cell whose read fails, as an unloaded section of a real ship's would. */
    void makeUnreadable(BlockCell cell) {
        unreadable.add(cell);
    }

    static ShipFrame identityFrame() {
        return new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
    }

    static ShipFrame translatedFrame(WorldPoint worldAnchor) {
        return new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, worldAnchor, Rotation.IDENTITY, 1.0);
    }

    static ShipFrame rotatedFrame(WorldPoint worldAnchor) {
        return new ShipFrame(
                OVERWORLD, ModelPoint.ORIGIN, worldAnchor, Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2), 1.0);
    }

    @Override
    public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
        // Every cell the ship has, solid or unreadable: an unreadable cell is still part of it.
        java.util.List<BlockCell> cells = new java.util.ArrayList<>(solidCells.keySet());
        cells.addAll(unreadable);
        if (cells.isEmpty()) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, ship));
        }
        int minX = cells.stream().mapToInt(BlockCell::x).min().orElseThrow();
        int minY = cells.stream().mapToInt(BlockCell::y).min().orElseThrow();
        int minZ = cells.stream().mapToInt(BlockCell::z).min().orElseThrow();
        int maxX = cells.stream().mapToInt(BlockCell::x).max().orElseThrow();
        int maxY = cells.stream().mapToInt(BlockCell::y).max().orElseThrow();
        int maxZ = cells.stream().mapToInt(BlockCell::z).max().orElseThrow();
        return ShipResult.of(BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)));
    }

    @Override
    public long maxSampleRegionCells() {
        return 32_768L;
    }

    @Override
    public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
        if (!ship.ship().equals(handle.ship())) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN, ship));
        }
        if (unreadable.contains(cell)) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, ship));
        }
        BlockTypeId type = solidCells.get(cell);
        return ShipResult.of(type == null ? BlockSample.empty(cell) : new BlockSample(cell, type, true));
    }

    @Override
    public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
        throw new UnsupportedOperationException("not needed by WeaponRaycast");
    }

    @Override
    public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
        return commitWithoutStructureNotification(plan);
    }

    @Override
    public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
        for (var mutation : plan.mutations()) {
            if (mutation instanceof dev.voidcraft.model.block.BlockMutation.RemoveBlock) {
                solidCells.remove(mutation.cell());
            } else if (mutation instanceof dev.voidcraft.model.block.BlockMutation.SetBlock set) {
                solidCells.put(set.cell(), set.type());
            } else {
                throw new UnsupportedOperationException("unexpected mutation");
            }
        }
        return ShipResult.of(new CommittedPlan(plan.plan(), plan.ship(), new dev.voidcraft.model.time.TickStamp(1),
                plan.mutations().size()));
    }

    @Override
    public void addStructureListener(ShipStructureListener listener) {
        throw new UnsupportedOperationException("not needed by WeaponRaycast");
    }
}
