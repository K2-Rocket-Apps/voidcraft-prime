package dev.voidcraft.domain.repair;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

final class RepairFixtures {

    private final RepairSystem repairs;
    private final TestBlocks blocks;
    private final TestInventory inventory;
    private final MutableAccess access;

    private RepairFixtures(RepairSystem repairs, TestBlocks blocks, TestInventory inventory, MutableAccess access) {
        this.repairs = repairs;
        this.blocks = blocks;
        this.inventory = inventory;
        this.access = access;
    }

    static RepairFixtures hull(ShipHandle ship, BlockCell cell, BlockTypeId type) {
        TestBlocks blocks = new TestBlocks(ship, cell, type);
        AtomicLong planIds = new AtomicLong(1L);
        return with(blocks, null, planIds::getAndIncrement);
    }

    static RepairFixtures with(TestBlocks blocks, EmergencyCableSystem cables) {
        AtomicLong planIds = new AtomicLong(1L);
        return with(blocks, cables, planIds::getAndIncrement);
    }

    static RepairFixtures with(TestBlocks blocks, EmergencyCableSystem cables, LongSupplier planIds) {
        TestInventory inventory = new TestInventory();
        MutableAccess access = new MutableAccess();
        RepairSystem repairs = new RepairSystem(
                RepairTuning.defaults(),
                blocks,
                new ComponentRegistry(new ComponentTypeCatalog()),
                access,
                inventory,
                Optional.empty(),
                Optional.ofNullable(cables),
                Optional.empty(),
                planIds);
        return new RepairFixtures(repairs, blocks, inventory, access);
    }

    RepairSystem repairs() {
        return repairs;
    }

    TestBlocks blocks() {
        return blocks;
    }

    TestInventory inventory() {
        return inventory;
    }

    MutableAccess access() {
        return access;
    }

    static final class MutableAccess implements RepairAccessPort {

        private boolean interrupted;

        void interrupt() {
            interrupted = true;
        }

        @Override
        public Optional<RepairFaultCode> validate(RepairActionKey action, dev.voidcraft.model.repair.RepairTask task) {
            return interrupted ? Optional.of(RepairFaultCode.INTERRUPTED) : Optional.empty();
        }
    }

    static final class TestInventory implements RepairInventoryPort {

        private final Map<RepairActionKey, State> reservations = new LinkedHashMap<>();
        private int consumed;
        private int refunded;

        @Override
        public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            State prior = reservations.putIfAbsent(action, State.HELD);
            return prior == null || prior == State.HELD
                    ? Optional.of(new RepairReservation(action))
                    : Optional.empty();
        }

        @Override
        public void consume(RepairReservation reservation) {
            if (reservations.replace(reservation.action(), State.HELD, State.CONSUMED)) {
                consumed++;
            }
        }

        @Override
        public void refund(RepairReservation reservation) {
            if (reservations.replace(reservation.action(), State.HELD, State.REFUNDED)) {
                refunded++;
            }
        }

        int reservationCount() {
            return reservations.size();
        }

        int consumedCount() {
            return consumed;
        }

        int refundCount() {
            return refunded;
        }

        private enum State {
            HELD,
            CONSUMED,
            REFUNDED
        }
    }

    static final class TestBlocks implements ShipBlockPort {

        private final ShipHandle ship;
        private final Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        private final List<BlockMutationPlan> committed = new ArrayList<>();

        TestBlocks(ShipHandle ship, BlockCell cell, BlockTypeId type) {
            this.ship = ship;
            if (!type.equals(BlockTypeId.AIR)) {
                blocks.put(cell, type);
            }
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle requested) {
            BlockCell cell = blocks.isEmpty() ? new BlockCell(0, 0, 0) : blocks.keySet().iterator().next();
            return ShipResult.of(BlockRegion.of(cell));
        }

        @Override
        public long maxSampleRegionCells() {
            return 32L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle requested, BlockCell cell) {
            return ShipResult.of(new BlockSample(cell, typeAt(cell), !typeAt(cell).equals(BlockTypeId.AIR)));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle requested, BlockRegion region) {
            return ShipResult.of(List.of());
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            for (BlockMutation mutation : plan.mutations()) {
                if (mutation instanceof BlockMutation.SetBlock set) {
                    blocks.put(set.cell(), set.type());
                } else {
                    blocks.remove(mutation.cell());
                }
            }
            committed.add(plan);
            return ShipResult.of(
                    new CommittedPlan(plan.plan(), plan.ship(), new TickStamp(0L), plan.mutations().size()));
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            return commit(plan);
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }

        BlockTypeId typeAt(BlockCell cell) {
            return blocks.getOrDefault(cell, BlockTypeId.AIR);
        }

        void place(BlockCell cell, BlockTypeId type) {
            blocks.put(cell, type);
        }

        List<BlockMutationPlan> committed() {
            return List.copyOf(committed);
        }
    }
}
