package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.repair.RepairAccessPort;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A ship in open space with drone bays, the real {@link RepairSystem} and the drone access and inventory chains as
 * production composes them: drones first, then players behind them.
 */
final class DroneRig {

    static final ShipHandle SHIP = new ShipHandle(new ShipKey(7L), new ShipEpoch(3L));
    static final ShipHandle OTHER = new ShipHandle(new ShipKey(8L), new ShipEpoch(1L));
    static final BlockTypeId PLATING = new BlockTypeId("voidcraft", "hull_plating");
    static final BlockTypeId CAPITAL_ARMOR = new BlockTypeId("voidcraft", "capital_armor");
    static final BlockTypeId CAPITAL_PLATE = new BlockTypeId("voidcraft", "capital_hull_plate");
    static final BlockTypeId BELT_ARMOR = new BlockTypeId("voidcraft", "belt_armor");
    static final BlockTypeId WALL_PANEL = new BlockTypeId("voidcraft", "wall_panel");
    static final BlockTypeId PARTS = new BlockTypeId("voidcraft", "component_parts");
    static final BlockTypeId CONSOLE_PARTS = new BlockTypeId("voidcraft", "console_parts");
    static final BlockTypeId CONDUIT = new BlockTypeId("voidcraft", "power_conduit");
    static final BlockTypeId COOLANT = new BlockTypeId("voidcraft", "coolant_conduit");
    static final BlockTypeId HELM_CONSOLE = new BlockTypeId("voidcraft", "helm_console");

    final Blocks blocks = new Blocks();
    final Airspace airspace = new Airspace();
    final Power power = new Power();
    final Cargo cargo = new Cargo();
    final boolean[] hostile = {false};
    final MatchSideRegistry sides = new MatchSideRegistry();
    final List<RepairActionKey> playerPortCalls = new ArrayList<>();
    final List<RepairActionKey> shipRuleCalls = new ArrayList<>();
    final AtomicReference<Optional<RepairFaultCode>> shipRuleAnswer = new AtomicReference<>(Optional.empty());
    final ComponentRegistry registry;
    final DroneNavigator navigator;
    final RepairDroneSystem drones;
    final RepairSystem repairs;
    private long tick;
    private long plans = 100;

    DroneRig() {
        this(DroneBayDoorPort.APERTURE);
    }

    DroneRig(DroneBayDoorPort doors) {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        navigator = new DroneNavigator(airspace);
        RepairSystem[] late = new RepairSystem[1];
        drones = new RepairDroneSystem(RepairDroneTuning.defaults(), DroneRepairBoard.late(() -> late[0]),
                new DroneTaskTiers(key -> registry.get(key).value().map(record -> record.typeId())),
                navigator, power, cargo, (ship, now) -> hostile[0], doors,
                new DroneFleetBattleLock(sides));
        sides.addListener(drones);
        RepairAccessPort players = (action, task) -> {
            playerPortCalls.add(action);
            return Optional.empty();
        };
        RepairAccessPort shipRule = (action, task) -> {
            shipRuleCalls.add(action);
            return shipRuleAnswer.get();
        };
        RepairInventoryPort playerStock = new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial m) {
                return Optional.of(new RepairReservation(action));
            }

            @Override
            public void consume(RepairReservation reservation) {
            }

            @Override
            public void refund(RepairReservation reservation) {
            }
        };
        AtomicLong ids = new AtomicLong(1L);
        repairs = new RepairSystem(RepairTuning.defaults(), blocks, registry,
                new DroneActorRoster(drones).accessBefore(shipRule, players),
                new DroneRepairInventory(drones).inventoryBefore(playerStock), Optional.empty(), Optional.empty(),
                Optional.empty(), ids::getAndIncrement);
        late[0] = repairs;
    }

    /** A bay at the origin opening toward +Z, with the hull a slab of cells at z = -1 .. -3. */
    static DroneBaySite bay(long id, ComponentGrade largest, int x) {
        return new DroneBaySite(new DroneBayId(id), largest, new BlockCell(x, 0, 0), new BlockCell(x, 0, 2),
                Optional.empty());
    }

    void stockLocker(BlockTypeId type, int count) {
        drones.stock(SHIP.ship(), type, count);
    }

    void fit(List<DroneBaySite> bays, int locker) {
        drones.fit(SHIP, bays, locker);
    }

    /** Destroys one block of the given type, as a committed weapon hit would, and returns its task. */
    RepairTask destroy(BlockTypeId type, BlockCell cell) {
        repairs.onDamageCommitted(plan(type, cell), now());
        return repairs.tasks(SHIP).stream().filter(task -> task.target() instanceof
                dev.voidcraft.model.repair.RepairTarget.Block block && block.cell().equals(cell)).findFirst()
                .orElseThrow();
    }

    DamagePlan plan(BlockTypeId type, BlockCell cell) {
        return new DamagePlan(DamagePlan.SCHEMA_VERSION, SHIP, plans, plans++, DamageKind.RAY, "weapon:impact:7",
                List.of(), List.of(), List.of(new BlockIntegrityChange(cell, type, 8, 8, 0)), List.of(),
                EnergyAccount.afterShield(1, 0, 0), new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                List.of(cell), List.of(), false);
    }

    /** One server tick in production order: drones, then repair advance, then commit. */
    void step() {
        TickStamp now = new TickStamp(++tick);
        drones.tick(now);
        repairs.advance(now);
        repairs.commit(now);
    }

    void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            step();
        }
    }

    /** Runs until the condition holds, failing after {@code limit} ticks. */
    int runUntil(java.util.function.BooleanSupplier done, int limit) {
        for (int i = 0; i < limit; i++) {
            if (done.getAsBoolean()) {
                return i;
            }
            step();
        }
        if (done.getAsBoolean()) {
            return limit;
        }
        throw new AssertionError("condition not reached in " + limit + " ticks");
    }

    TickStamp now() {
        return new TickStamp(tick);
    }

    void takeIntoMatch() {
        sides.assignShip(SHIP.ship(), new SideId("blue"));
    }

    /** A hull with no blocks but those the test places; the drone system reads it through {@link Airspace}. */
    final class Blocks implements ShipBlockPort {
        final Map<BlockCell, BlockTypeId> cells = new LinkedHashMap<>();

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle requested) {
            return ShipResult.of(BlockRegion.between(new BlockCell(-64, -64, -64), new BlockCell(64, 64, 64)));
        }

        @Override
        public long maxSampleRegionCells() {
            return 32L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle requested, BlockCell cell) {
            BlockTypeId type = cells.getOrDefault(cell, BlockTypeId.AIR);
            return ShipResult.of(new BlockSample(cell, type, !type.equals(BlockTypeId.AIR)));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle requested, BlockRegion region) {
            return ShipResult.of(List.of());
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            for (BlockMutation mutation : plan.mutations()) {
                if (mutation instanceof BlockMutation.SetBlock set) {
                    cells.put(set.cell(), set.type());
                    airspace.block(set.cell());
                } else {
                    cells.remove(mutation.cell());
                    airspace.open(mutation.cell());
                }
            }
            return ShipResult.of(new CommittedPlan(plan.plan(), plan.ship(), new TickStamp(0L),
                    plan.mutations().size()));
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            return commit(plan);
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }
    }

    /** Open space except blocked cells; every change bumps the revision. */
    static final class Airspace implements DroneAirspace {
        Optional<PoseStep> carrierStep = Optional.empty();
        /** What a turning carrier does to each body on its own; still by default. */
        java.util.function.UnaryOperator<dev.voidcraft.model.space.ModelPoint> carrierDrift = pose -> pose;

        @Override
        public long revision(ShipKey ship, TickStamp now) {
            return revision;
        }

        @Override
        public PoseStep stabilizePose(ShipKey ship, dev.voidcraft.model.space.ModelPoint pose,
                dev.voidcraft.model.drone.DroneAirframeBounds body, TickStamp now) {
            return carrierStep.orElseGet(() -> {
                var drifted = carrierDrift.apply(pose);
                return new PoseStep(drifted, drifted.equals(pose) ? Passage.OPEN : Passage.BLOCKED);
            });
        }

        final Set<BlockCell> blocked = new HashSet<>();
        final Map<BlockCell, List<BlockCollisionBox>> shapes = new HashMap<>();
        final Set<BlockCell> unknown = new HashSet<>();
        long revision = 1;
        int reads;
        private long copied;
        private Set<BlockCell> wallCopy = Set.of();
        private Map<BlockCell, List<BlockCollisionBox>> shapeCopy = Map.of();

        void block(BlockCell cell) {
            shapes.remove(cell);
            blocked.add(cell);
            revision++;
        }

        void blockShape(BlockCell cell, List<BlockCollisionBox> boxes) {
            block(cell);
            shapes.put(cell, List.copyOf(boxes));
        }

        void open(BlockCell cell) {
            shapes.remove(cell);
            blocked.remove(cell);
            revision++;
        }

        @Override
        public Box read(ShipKey ship, BlockRegion box, TickStamp now) {
            reads++;
            if (copied != revision || wallCopy.size() != blocked.size() || shapeCopy.size() != shapes.size()) {
                // One copy a revision: a whole fleet reads this airspace thousands of times between two edits.
                copied = revision;
                wallCopy = new HashSet<>(blocked);
                shapeCopy = new HashMap<>(shapes);
            }
            long seen = revision;
            Set<BlockCell> wall = wallCopy;
            Set<BlockCell> fog = Set.copyOf(unknown);
            Map<BlockCell, List<BlockCollisionBox>> geometry = shapeCopy;
            return new Box() {
                @Override
                public long revision() {
                    return seen;
                }

                @Override
                public Passage passage(BlockCell cell) {
                    if (fog.contains(cell)) {
                        return Passage.UNKNOWN;
                    }
                    return wall.contains(cell) ? Passage.BLOCKED : Passage.OPEN;
                }

                @Override
                public List<BlockCollisionBox> collisionShape(BlockCell cell) {
                    return geometry.getOrDefault(cell, wall.contains(cell)
                            ? List.of(BlockCollisionBox.FULL_CELL) : List.of());
                }
            };
        }
    }

    /** Ship power: on or off, with every draw recorded by watts. */
    static final class Power implements DronePowerPort {
        boolean on = true;
        DroneBayId unpoweredBay;
        final Map<Integer, Integer> draws = new HashMap<>();

        @Override
        public boolean draw(ShipKey ship, DroneBaySite bay, int watts, TickStamp tick) {
            boolean delivered = on && !bay.id().equals(unpoweredBay);
            if (delivered) {
                draws.merge(watts, 1, Integer::sum);
            }
            return delivered;
        }
    }

    /** Ship cargo per ship; only the asking ship's containers ever answer. */
    static final class Cargo implements ShipCargoPort {
        final Map<ShipKey, Map<BlockTypeId, Integer>> holds = new HashMap<>();
        final Set<BlockTypeId> refusedWithdrawals = new HashSet<>();
        int withdrawCalls;

        void put(ShipKey ship, BlockTypeId type, int count) {
            holds.computeIfAbsent(ship, key -> new HashMap<>()).merge(type, count, Integer::sum);
        }

        int count(ShipKey ship, BlockTypeId type) {
            return holds.getOrDefault(ship, Map.of()).getOrDefault(type, 0);
        }

        @Override
        public List<RepairMaterial> observedCargo(ShipKey ship) {
            return holds.getOrDefault(ship, Map.of()).entrySet().stream()
                    .filter(e -> e.getValue() > 0)
                    .map(e -> new RepairMaterial(e.getKey(), e.getValue())).toList();
        }

        @Override
        public int withdraw(ShipKey ship, BlockTypeId type, int max) {
            withdrawCalls++;
            if (refusedWithdrawals.contains(type)) {
                return 0;
            }
            Map<BlockTypeId, Integer> hold = holds.getOrDefault(ship, new HashMap<>());
            int taken = Math.min(max, hold.getOrDefault(type, 0));
            if (taken > 0) {
                hold.merge(type, -taken, Integer::sum);
            }
            return taken;
        }

        @Override
        public int deposit(ShipKey ship, BlockTypeId type, int count) {
            put(ship, type, count);
            return count;
        }
    }
}
