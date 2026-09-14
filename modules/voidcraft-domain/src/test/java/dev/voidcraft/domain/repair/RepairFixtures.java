package dev.voidcraft.domain.repair;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

final class RepairFixtures {

    private final RepairSystem repairs;
    private final TestBlocks blocks;
    private final TestInventory inventory;
    private final MutableAccess access;
    private final ComponentRegistry registry;
    private final TestHazards hazards;
    private final TestCoolant coolant;

    private RepairFixtures(
            RepairSystem repairs,
            TestBlocks blocks,
            TestInventory inventory,
            MutableAccess access,
            ComponentRegistry registry,
            TestHazards hazards,
            TestCoolant coolant) {
        this.repairs = repairs;
        this.blocks = blocks;
        this.inventory = inventory;
        this.access = access;
        this.registry = registry;
        this.hazards = hazards;
        this.coolant = coolant;
    }

    static RepairFixtures hull(ShipHandle ship, BlockCell cell, BlockTypeId type) {
        TestBlocks blocks = new TestBlocks(ship, cell, type);
        AtomicLong planIds = new AtomicLong(1L);
        return with(blocks, null, planIds::getAndIncrement);
    }

    /**
     * A one-cell hull fixture whose inventory calls a case can observe directly.
     *
     * @param ship the ship this fixture answers for
     * @param cell the one interesting cell
     * @param type the block that starts at that cell
     * @param inventory the escrow port to install instead of the default recording one
     * @return the fixture
     */
    static RepairFixtures hull(
            ShipHandle ship, BlockCell cell, BlockTypeId type, RepairInventoryPort inventory) {
        TestBlocks blocks = new TestBlocks(ship, cell, type);
        AtomicLong planIds = new AtomicLong(1L);
        MutableAccess access = new MutableAccess();
        TestHazards hazards = new TestHazards();
        TestCoolant coolant = new TestCoolant();
        ComponentRegistry registry = new ComponentRegistry(new ComponentTypeCatalog());
        RepairSystem repairs = new RepairSystem(
                RepairTuning.defaults(),
                blocks,
                registry,
                access,
                inventory,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                planIds::getAndIncrement);
        // The caller owns this port, so this fixture has nothing to report about it. Handing back
        // a fresh recorder the system never touches would make `inventory().consumedCount() == 0`
        // pass for the wrong reason; null makes the accessor say so instead.
        TestInventory observed = inventory instanceof TestInventory typed ? typed : null;
        return new RepairFixtures(repairs, blocks, observed, access, registry, null, null);
    }

    static RepairFixtures with(TestBlocks blocks, EmergencyCableSystem cables) {
        AtomicLong planIds = new AtomicLong(1L);
        return with(blocks, cables, planIds::getAndIncrement);
    }

    static RepairFixtures with(TestBlocks blocks, EmergencyCableSystem cables, LongSupplier planIds) {
        return build(blocks, cables, planIds, new ComponentRegistry(new ComponentTypeCatalog()), false);
    }

    /**
     * A fixture whose hazard and coolant seams are present, so the families that repair something
     * other than a block can be driven through the same authoritative gate.
     *
     * @param blocks the authoritative block port this ship answers from
     * @param cables the emergency-cable system, or {@code null} when a case does not need one
     * @param registry the component registry the case registers its own components into
     * @return a fixture wired the way {@code VoidcraftBootstrap} wires the production system
     */
    static RepairFixtures full(TestBlocks blocks, EmergencyCableSystem cables, ComponentRegistry registry) {
        AtomicLong planIds = new AtomicLong(1L);
        return build(blocks, cables, planIds::getAndIncrement, registry, true);
    }

    private static RepairFixtures build(
            TestBlocks blocks,
            EmergencyCableSystem cables,
            LongSupplier planIds,
            ComponentRegistry registry,
            boolean optionalPorts) {
        TestInventory inventory = new TestInventory();
        MutableAccess access = new MutableAccess();
        TestHazards hazards = new TestHazards();
        TestCoolant coolant = new TestCoolant();
        RepairSystem repairs = new RepairSystem(
                RepairTuning.defaults(),
                blocks,
                registry,
                access,
                inventory,
                optionalPorts ? Optional.of(hazards) : Optional.empty(),
                Optional.ofNullable(cables),
                optionalPorts ? Optional.of(coolant) : Optional.empty(),
                planIds);
        return new RepairFixtures(
                repairs,
                blocks,
                inventory,
                access,
                registry,
                optionalPorts ? hazards : null,
                optionalPorts ? coolant : null);
    }

    RepairSystem repairs() {
        return repairs;
    }

    TestBlocks blocks() {
        return blocks;
    }

    TestInventory inventory() {
        return require(inventory, "inventory", "this fixture's escrow port is caller-owned");
    }

    MutableAccess access() {
        return access;
    }

    ComponentRegistry registry() {
        return registry;
    }

    TestHazards hazards() {
        return require(hazards, "hazard port", "build it with full(...) to wire one");
    }

    TestCoolant coolant() {
        return require(coolant, "coolant port", "build it with full(...) to wire one");
    }

    /**
     * Refuses a collaborator this fixture never wired into the system under test.
     *
     * <p>Returning a disconnected stub instead would let a case assert on an object the repair
     * system cannot see, and pass for a reason that has nothing to do with the behaviour it names.
     */
    private static <T> T require(T value, String name, String remedy) {
        if (value == null) {
            throw new IllegalStateException("this fixture wires no " + name + "; " + remedy);
        }
        return value;
    }

    static final class MutableAccess implements RepairAccessPort {

        private RepairFaultCode fault;
        private int validations;

        void interrupt() {
            fault = RepairFaultCode.INTERRUPTED;
        }

        /** Refuses every later validation with one named server-side verdict. */
        void refuse(RepairFaultCode named) {
            fault = named;
        }

        /** Restores the permissive verdict, so a case can prove recovery rather than only refusal. */
        void allow() {
            fault = null;
        }

        int validations() {
            return validations;
        }

        @Override
        public Optional<RepairFaultCode> validate(RepairActionKey action, dev.voidcraft.model.repair.RepairTask task) {
            validations++;
            return Optional.ofNullable(fault);
        }
    }

    /** A hazard seam whose active cells a case sets, and whose suppression it can refuse. */
    static final class TestHazards implements RepairHazardPort {

        private final Set<BlockCell> active = new LinkedHashSet<>();
        private boolean suppressible = true;

        void ignite(BlockCell cell) {
            active.add(cell);
        }

        void refuseSuppression() {
            suppressible = false;
        }

        boolean burning(BlockCell cell) {
            return active.contains(cell);
        }

        @Override
        public boolean activeAt(ShipKey ship, BlockCell cell) {
            return active.contains(cell);
        }

        @Override
        public boolean suppress(ShipKey ship, BlockCell cell) {
            if (!suppressible) {
                return false;
            }
            return active.remove(cell);
        }
    }

    /** A reactor-cooling seam that answers the same faults {@code ReactorThermalSystem} retains. */
    static final class TestCoolant implements RepairCoolantPort {

        private final Set<ComponentKey> damaged = new LinkedHashSet<>();
        private boolean repairable = true;

        void damage(ComponentKey component) {
            damaged.add(component);
        }

        void refuseRepair() {
            repairable = false;
        }

        boolean damaged(ComponentKey component) {
            return damaged.contains(component);
        }

        @Override
        public boolean needsRepair(ShipHandle ship, ComponentKey component) {
            return damaged.contains(component);
        }

        @Override
        public boolean repair(ShipHandle ship, ComponentKey component, TickStamp tick) {
            if (!repairable) {
                return false;
            }
            return damaged.remove(component);
        }
    }

    static final class TestInventory implements RepairInventoryPort {

        private final Map<RepairActionKey, State> reservations = new LinkedHashMap<>();
        private final Map<RepairActionKey, RepairMaterial> materials = new LinkedHashMap<>();
        private final List<RepairToolId> requestedTools = new ArrayList<>();
        private int consumed;
        private int refunded;
        private boolean stocked = true;

        /** Empties the crew's stores, so the next reservation refuses without moving inventory. */
        void exhaust() {
            stocked = false;
        }

        /** Restocks, so a case can prove the same action succeeds once the material exists. */
        void restock() {
            stocked = true;
        }

        /** The exact material the server asked to escrow for one action, if it asked at all. */
        Optional<RepairMaterial> escrowedFor(RepairActionKey action) {
            return Optional.ofNullable(materials.get(action));
        }

        /** Every tool identity the server validated a reservation against, in request order. */
        List<RepairToolId> requestedTools() {
            return List.copyOf(requestedTools);
        }

        /** Whether this exact action's escrow is still held rather than consumed or refunded. */
        boolean held(RepairActionKey action) {
            return reservations.get(action) == State.HELD;
        }

        /** Whether this exact action's escrow was returned to the crew. */
        boolean refunded(RepairActionKey action) {
            return reservations.get(action) == State.REFUNDED;
        }

        /** Whether this exact action's escrow was spent on a committed physical outcome. */
        boolean consumed(RepairActionKey action) {
            return reservations.get(action) == State.CONSUMED;
        }

        @Override
        public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            requestedTools.add(tool);
            if (!stocked) {
                return Optional.empty();
            }
            State prior = reservations.putIfAbsent(action, State.HELD);
            materials.putIfAbsent(action, material);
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
        private boolean refusing;

        TestBlocks(ShipHandle ship, BlockCell cell, BlockTypeId type) {
            this.ship = ship;
            if (!type.equals(BlockTypeId.AIR)) {
                blocks.put(cell, type);
            }
        }

        /** An empty hull a case fills itself, for scenarios with more than one interesting cell. */
        TestBlocks(ShipHandle ship) {
            this.ship = ship;
        }

        /** Refuses every later commit, standing in for a world that rejects the mutation plan. */
        void refuseCommits() {
            refusing = true;
        }

        /** Whether a temporary cable block is physically present at one cell. */
        boolean cableAt(BlockCell cell) {
            return typeAt(cell).equals(PowerTypes.EMERGENCY_CABLE_BLOCK);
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
            if (refusing) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, plan.ship()));
            }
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
