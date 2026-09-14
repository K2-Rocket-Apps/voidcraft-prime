package dev.voidcraft.adapter.fake.repair;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.repair.EmergencyCableSystem;
import dev.voidcraft.domain.repair.EmergencyCableTuning;
import dev.voidcraft.domain.repair.RepairAccessPort;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.repair.EmergencyCable;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The production composition Issue #33's restoration cases run on, over the fake Ship API.
 *
 * <p>Everything here is the shipped system wired the way {@code VoidcraftBootstrap} wires it:
 * {@code IncrementalComponentDiscovery} authors components from blocks, {@code
 * CompartmentTopologySystem} derives rooms from the same blocks, {@code PowerNetworkSystem} and
 * {@code PowerAllocationSystem} derive networks and served watts, {@code
 * CompartmentAtmosphereSystem} moves gas over the published topology, and {@code RepairSystem}
 * sits in P3 and P8 exactly where the production tick puts it. The phase order in {@link #step} is
 * {@code VoidcraftBootstrap}'s order, not a convenient one.
 *
 * <p>The two seams that need a game runtime in production — {@code FabricRepairAccess} and {@code
 * FabricRepairInventory} — are represented here by the ports ADR-0038 D1 names as the drone and
 * NPC extension point. What a case exercises is therefore the repair system's <em>use</em> of an
 * authoritative verdict and an escrow, not any particular way of computing one.
 */
final class RepairIntegrationHarness {

    /** Authoritative block samples one P2 classification pass may read. */
    private static final int CELL_BUDGET = 8_192;

    /** The one crew member every case works as. */
    private static final ActorKey CREW = new ActorKey(4_100L);

    private final FakeShipWorld world = new FakeShipWorld();
    private final ShipKey ship;
    private final AtomicLong planIds = new AtomicLong(1L);

    final ComponentRegistry registry;
    final IncrementalComponentDiscovery discovery;
    final CompartmentTopologySystem atmosphere;
    final CompartmentAtmosphereSystem gas;
    final PowerNetworkSystem power;
    final PowerAllocationSystem allocation;
    final RepairSystem repairs;
    final EmergencyCableSystem emergencyCables;
    final ScriptedAccess access = new ScriptedAccess();
    final CountingInventory inventory = new CountingInventory();

    private RepairIntegrationHarness() {
        ship = world.addShip(
                new ShipFrame(
                        FakeShipWorld.OVERWORLD,
                        new ModelPoint(4.5, 1.5, 2.5),
                        new WorldPoint(1000, 80, 1000),
                        Rotation.IDENTITY,
                        1.0),
                new MassProperties(20_000.0, new ModelPoint(4.5, 1.5, 2.5)),
                RepairShip.blocks());

        ComponentTypeCatalog types = new ComponentTypeCatalog();
        AtmosphereTypes.registerInto(types);
        PowerTypes.registerInto(types);
        registry = new ComponentRegistry(types);

        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        AtmosphereDiscoveryRules.registerInto(rules);
        PowerDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());

        atmosphere = new CompartmentTopologySystem(
                new CompartmentTopologyScheduler(CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new),
                ProductionSealCatalog.create(),
                world.blocks(),
                registry,
                Optional.empty(),
                CompartmentTopologySystem.DEFAULT_LOOSE_CELL_CAPACITY,
                CompartmentTopologySystem.DEFAULT_PENDING_REGION_CAPACITY);
        power = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power, Optional.empty());
        gas = new CompartmentAtmosphereSystem(
                atmosphere, registry, allocation, AtmosphereTuning.defaults(), Optional.empty());

        emergencyCables = new EmergencyCableSystem(
                EmergencyCableTuning.defaults(), world.blocks(), planIds::getAndIncrement);
        repairs = new RepairSystem(
                RepairTuning.defaults(),
                world.blocks(),
                registry,
                access,
                inventory,
                Optional.empty(),
                Optional.of(emergencyCables),
                Optional.empty(),
                planIds::getAndIncrement);

        world.blocks().addStructureListener(atmosphere);
        registry.addListener(atmosphere);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(atmosphere);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(gas);
        world.lifecycle().addLifecycleListener(emergencyCables);
        world.lifecycle().addLifecycleListener(repairs);

        // The ship was born before any listener existed; one unload/reload round is how a late
        // subscriber honestly observes its lifecycle, and it is the path a real restart takes.
        world.suspend(ship);
        world.reload(ship);
    }

    /**
     * A ship whose topology, networks, and gas have all converged.
     *
     * @return the settled harness
     */
    static RepairIntegrationHarness settledShip() {
        RepairIntegrationHarness harness = new RepairIntegrationHarness();
        harness.settle();
        return harness;
    }

    ShipHandle handle() {
        return world.handleOf(ship);
    }

    ShipKey shipKey() {
        return ship;
    }

    /** One whole server tick, in {@code VoidcraftBootstrap}'s phase order. */
    void step() {
        TickStamp tick = world.tick();

        // P2: block notifications reach discovery and the compartment mirror.
        discovery.processDiscovery(tick, CELL_BUDGET);
        atmosphere.applyStructureEvents(tick, CELL_BUDGET);

        // P3: transient reservations and bounded repair progress, before the solve decides.
        repairs.advance(tick);
        gas.declareDemand(handle(), tick);

        // P4: publish completed bounded topology jobs.
        atmosphere.pumpTopology();
        power.pumpTopology();

        // P5: routing and allocation.
        allocation.solve(handle(), tick);

        // P6: systems, against the watts they actually received.
        gas.solve(handle(), tick);

        // P8: commit. Repairs land here, then the sweep classifies what they dirtied so a sealed
        // or opened cell reaches this same tick's mirror rather than waiting for the next P2.
        repairs.commit(tick);
        repairs.expireEmergencyCables(tick);
        discovery.processOwnership(tick, 512);
        atmosphere.applyStructureEvents(tick, CELL_BUDGET);

        world.advanceTick();
    }

    /** Steps a fixed number of ticks, whatever the convergence state. */
    void run(int ticks) {
        for (int index = 0; index < ticks; index++) {
            step();
        }
    }

    /** Steps until compartment topology, discovery, and the power graph have all converged. */
    CompartmentPublishedView settle() {
        for (int pass = 0; pass < 2_048; pass++) {
            step();
            var powerView = power.published(ship).orElse(null);
            if (!discovery.hasPendingDiscovery()
                    && !atmosphere.dirty(ship)
                    && atmosphere.published(ship).isPresent()
                    && powerView != null
                    && !powerView.dirty()
                    && !power.dirty(ship)) {
                return atmosphere.published(ship).orElseThrow();
            }
        }
        throw new IllegalStateException("the repair fixture did not settle");
    }

    /** The authoritative block type at one cell, or air. */
    BlockTypeId blockAt(BlockCell cell) {
        return world.blocks().sample(handle(), cell).value()
                .map(sample -> sample.type())
                .orElse(BlockTypeId.AIR);
    }

    /**
     * Cuts one block out of the world and records the work order damage would have recorded.
     *
     * <p>{@code authorBlockChange} is the ordinary structure path — discovery drops the component
     * and both topology schedulers rebuild from it — and {@code RepairSystem.report} is the exact
     * call {@code onDamageCommitted} makes when a committed plan destroys a cell. Splitting the
     * two apart is what lets a case name one cell precisely instead of accepting whatever a blast
     * radius happened to take with it.
     *
     * @param cell the ship-local cell to cut out
     * @param kind the repair family the server would have minted
     * @param restored the exact block type the server observed being destroyed
     */
    void cutAndReport(BlockCell cell, RepairKind kind, BlockTypeId restored) {
        world.authorBlockChange(ship, new BlockMutation.RemoveBlock(cell));
        repairs.report(handle(), kind, new RepairTarget.Block(cell), restored, "test:cut", world.tick());
        settle();
    }

    /** The server-issued work order standing at one cell, if there is one. */
    Optional<RepairTask> repairTaskAt(BlockCell cell) {
        return repairs.tasks(handle()).stream()
                .filter(task -> task.target() instanceof RepairTarget.Block block && block.cell().equals(cell))
                .findFirst();
    }

    /**
     * Runs one repair at a cell to completion through real ticks, then settles.
     *
     * @param cell the damaged cell
     * @param actionId a distinct action id for this crew member's click
     * @return the settled result
     */
    RepairResult repairAt(BlockCell cell, long actionId) {
        RepairTask task = repairTaskAt(cell).orElseThrow(
                () -> new IllegalStateException("no repair task stands at " + cell));
        RepairActionKey action = new RepairActionKey(CREW, actionId);
        RepairResult started = repairs.start(
                new RepairRequest(action, task.id(), task.target()), world.tick());
        if (started.status() == RepairStatus.REFUSED) {
            return started;
        }
        return settleAction(action, cell);
    }

    /**
     * Starts a repair without waiting for it, so a case can change the world mid-work.
     *
     * @param cell the damaged cell
     * @param actionId a distinct action id
     * @return the start result
     */
    RepairResult beginRepairAt(BlockCell cell, long actionId) {
        RepairTask task = repairTaskAt(cell).orElseThrow(
                () -> new IllegalStateException("no repair task stands at " + cell));
        return repairs.start(
                new RepairRequest(new RepairActionKey(CREW, actionId), task.id(), task.target()),
                world.tick());
    }

    /**
     * Repairs a cell and reads one load's served watts on the very tick the block commits.
     *
     * <p>This is the separation acceptance criterion 3 is about. P8 commits the block; the power
     * graph does not rebuild until a later P4 and the allocation does not re-solve until a later
     * P5. Reading the allocation on the commit tick therefore answers a question no settled
     * assertion can: did the repair restore behaviour by fixing the cause, or by writing the
     * derived state itself?
     *
     * @param cell the damaged cell
     * @param actionId a distinct action id
     * @param load the downstream component to read
     * @return served watts as of the tick the physical commit happened on
     */
    int repairAndReadWattsOnCommitTick(BlockCell cell, long actionId, ComponentKey load) {
        RepairTask task = repairTaskAt(cell).orElseThrow(
                () -> new IllegalStateException("no repair task stands at " + cell));
        RepairActionKey action = new RepairActionKey(CREW, actionId);
        repairs.start(new RepairRequest(action, task.id(), task.target()), world.tick());
        for (int pass = 0; pass < 128; pass++) {
            boolean wasAir = blockAt(cell).equals(BlockTypeId.AIR);
            step();
            if (wasAir && !blockAt(cell).equals(BlockTypeId.AIR)) {
                return deliveredWatts(load);
            }
        }
        throw new IllegalStateException("the repair at " + cell + " never committed");
    }

    /**
     * Places one temporary emergency cable at an empty cell, through the production action path.
     *
     * @param cell the empty ship-local cell to run the cable through
     * @param actionId a distinct action id
     * @return the settled result, empty when the cell could not carry a cable at all
     */
    Optional<RepairResult> installEmergencyCable(BlockCell cell, long actionId) {
        RepairActionKey action = new RepairActionKey(CREW, actionId);
        Optional<RepairResult> started = repairs.startEmergencyCable(
                action, handle(), cell, "test:cable", world.tick());
        if (started.isEmpty() || started.orElseThrow().status() == RepairStatus.REFUSED) {
            return started;
        }
        return Optional.of(settleAction(action, cell));
    }

    /** Expires every temporary cable by stepping past the configured lifetime. */
    void expireEveryCable() {
        run(EmergencyCableTuning.defaults().durationTicks() + 2);
        settle();
    }

    /** The temporary cables this server still retains for the ship. */
    List<EmergencyCable> cablesOnShip() {
        return emergencyCables.snapshot(ship);
    }

    /** The bounded damage-control tasks this ship currently reports. */
    List<DamageControlTask> damageControlTasks() {
        return repairs.damageControlTasks(ship);
    }

    /** The version stamp station reports use to notice the task list changed. */
    long repairTaskVersion() {
        return repairs.taskVersion(ship);
    }

    /**
     * Delivered watts for one component this tick, or zero when it was served nothing.
     *
     * <p>A physical power node and a transiently attached load are answered from two different
     * maps on the same view: {@code consumers} is keyed by the node id a discovered consumer block
     * owns, and {@code attached} by the component key a system like life support reserves under.
     * Reading both is what lets one case compare a conduit-fed consumer with a life-support unit.
     *
     * @param component the component to read
     * @return served watts
     */
    int deliveredWatts(ComponentKey component) {
        return allocation.last(ship)
                .map(view -> {
                    PowerConsumerShare attached = view.attached().get(component);
                    if (attached != null) {
                        return attached.served();
                    }
                    PowerConsumerShare node = view.consumers().get(PowerNodeId.ofComponent(component));
                    return node == null ? 0 : node.served();
                })
                .orElse(0);
    }

    /** Demanded watts for one component this tick, or zero when it declared none. */
    int demandedWatts(ComponentKey component) {
        return allocation.last(ship)
                .map(view -> {
                    PowerConsumerShare attached = view.attached().get(component);
                    if (attached != null) {
                        return attached.demand();
                    }
                    PowerConsumerShare node = view.consumers().get(PowerNodeId.ofComponent(component));
                    return node == null ? 0 : node.demand();
                })
                .orElse(0);
    }

    /** The component discovered at one cell, when one exists. */
    Optional<ComponentRecord> componentAt(BlockCell cell) {
        for (ComponentRecord record : registry.recordsOf(ship)) {
            if (cell.equals(record.placement().cell())) {
                return Optional.of(record);
            }
        }
        return Optional.empty();
    }

    /** The key of the component discovered at one cell. */
    ComponentKey keyAt(BlockCell cell) {
        return componentAt(cell)
                .orElseThrow(() -> new IllegalStateException("no component stands at " + cell))
                .key();
    }

    /** Pressure in the compartment containing one cell, or zero when it has none. */
    double pressureAt(BlockCell cell) {
        Map<CompartmentId, CompartmentAtmosphereStatus> statuses = gas.statuses(ship);
        return atmosphere.published(ship)
                .flatMap(view -> view.lookup().compartmentAt(cell))
                .map(statuses::get)
                .map(CompartmentAtmosphereStatus::pressurePascals)
                .orElse(0.0);
    }

    private RepairResult settleAction(RepairActionKey action, BlockCell cell) {
        for (int pass = 0; pass < 128; pass++) {
            step();
            RepairResult current = repairs.resultOf(action).orElseThrow();
            if (current.status() != RepairStatus.STARTED && current.status() != RepairStatus.READY_TO_COMMIT) {
                settle();
                return current;
            }
        }
        throw new IllegalStateException("the action at " + cell + " never settled");
    }

    /** The server-side authority, range, protection, and hazard gate for repair work. */
    static final class ScriptedAccess implements RepairAccessPort {

        private RepairFaultCode refusal;

        /** Refuses every later validation with one named verdict. */
        void refuse(RepairFaultCode named) {
            refusal = named;
        }

        /** Restores the permissive verdict. */
        void allow() {
            refusal = null;
        }

        @Override
        public Optional<RepairFaultCode> validate(RepairActionKey action, RepairTask task) {
            return Optional.ofNullable(refusal);
        }
    }

    /** The authoritative escrow seam, standing in for the Fabric player-inventory gateway. */
    static final class CountingInventory implements RepairInventoryPort {

        private final Map<RepairActionKey, Boolean> held = new LinkedHashMap<>();
        private int reserved;
        private int consumed;
        private int refunded;

        int reservedCount() {
            return reserved;
        }

        int consumedCount() {
            return consumed;
        }

        int refundedCount() {
            return refunded;
        }

        @Override
        public Optional<RepairReservation> reserve(
                RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            if (held.putIfAbsent(action, Boolean.TRUE) == null) {
                reserved++;
            }
            return Optional.of(new RepairReservation(action));
        }

        @Override
        public void consume(RepairReservation reservation) {
            if (Boolean.TRUE.equals(held.replace(reservation.action(), Boolean.FALSE))) {
                consumed++;
            }
        }

        @Override
        public void refund(RepairReservation reservation) {
            if (Boolean.TRUE.equals(held.replace(reservation.action(), Boolean.FALSE))) {
                refunded++;
            }
        }
    }
}
