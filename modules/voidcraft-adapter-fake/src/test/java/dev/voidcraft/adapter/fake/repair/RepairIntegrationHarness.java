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
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.repair.EmergencyCableSystem;
import dev.voidcraft.domain.repair.EmergencyCableTuning;
import dev.voidcraft.domain.repair.RepairAccessPort;
import dev.voidcraft.domain.repair.RepairCoolantPort;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerLinkLoad;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorTuning;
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
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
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
 *
 * <p>What this composition deliberately leaves out, so nothing here reads as an accidental
 * omission: {@code DecompressionSystem} and {@code HazardSystem} are not composed, shields are
 * constructed only because {@code DamageEngine} requires them and are never driven, and
 * replication, persistence, and the station surfaces have no phase. The protection policy is
 * {@code ALLOW_ALL} rather than production's fail-closed default, because ADR-0038 D5's admission
 * blocker is a separate issue's subject and these cases need a committed plan to exist at all.
 */
final class RepairIntegrationHarness {

    /** Authoritative block samples one discovery pass may read; {@code VoidcraftBootstrap}'s value. */
    private static final int DISCOVERY_CELL_BUDGET = 4_096;

    /** Authoritative block samples one compartment classification pass may read; the same value. */
    private static final int ATMOSPHERE_CELL_BUDGET = 4_096;

    /** Components one ownership pass may migrate; the same value. */
    private static final int OWNERSHIP_COMPONENT_BUDGET = 256;

    /**
     * Energy for the one-cell hits these cases fire.
     *
     * <p>Large enough to destroy the toughest block in {@link RepairShip} outright, because what
     * every case needs is a <em>destroyed</em> cell — a partially damaged one mints no block task.
     */
    private static final int BLAST_ENERGY = 4_096;

    /** The midpoint of the legal shield band; unread on the internal-secondary ingress. */
    private static final int NEUTRAL_FREQUENCY_DECI_GHZ =
            (ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                    + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) / 2;

    /** The one crew member every case works as. */
    private static final ActorKey CREW = new ActorKey(4_100L);

    private final FakeShipWorld world = new FakeShipWorld();
    private final ShipKey ship;
    private final AtomicLong planIds = new AtomicLong(1L);

    /** The registry every discovered component lives in. */
    final ComponentRegistry registry;

    /** Authors components from authoritative blocks. */
    final IncrementalComponentDiscovery discovery;

    /** Derives compartments from the same blocks; this is topology, not gas. */
    final CompartmentTopologySystem atmosphere;

    /** Moves gas over the published compartment topology; this is gas, not topology. */
    final CompartmentAtmosphereSystem atmosphereGas;

    /** Derives power networks from discovered power nodes. */
    final PowerNetworkSystem power;

    /** Solves served watts against the published network. */
    final PowerAllocationSystem allocation;

    /** Supplies ADR-0017's generation ceilings and the retained reactor cooling faults. */
    final ReactorThermalSystem reactors;

    /** Bound only so {@code DamageEngine} can read a frame version; never charged or driven. */
    final ShieldSystem shields;

    /** The authoritative damage pipeline; the only thing that mints repair work here. */
    final DamageEngine damage;

    /** The bounded repair work loop under test. */
    final RepairSystem repairs;

    /** Temporary cable lifetimes; the power graph owns everything else about a cable. */
    final EmergencyCableSystem emergencyCables;

    /** Stands in for {@code FabricRepairAccess} at the port ADR-0038 D1 names. */
    final ScriptedAccess access = new ScriptedAccess();

    /** Stands in for {@code FabricRepairInventory} at the port ADR-0038 D1 names. */
    final CountingInventory inventory = new CountingInventory();

    private RepairIntegrationHarness() {
        this(RepairShip.blocks());
    }

    private RepairIntegrationHarness(Map<BlockCell, BlockTypeId> blocks) {
        ship = world.addShip(
                new ShipFrame(
                        FakeShipWorld.OVERWORLD,
                        new ModelPoint(4.5, 1.5, 2.5),
                        new WorldPoint(1000, 80, 1000),
                        Rotation.IDENTITY,
                        1.0),
                new MassProperties(20_000.0, new ModelPoint(4.5, 1.5, 2.5)),
                blocks);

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
        reactors = new ReactorThermalSystem(
                registry, power, allocation, ReactorTuning.defaults(), Optional.empty());
        allocation.governGeneration(reactors);
        atmosphereGas = new CompartmentAtmosphereSystem(
                atmosphere, registry, allocation, AtmosphereTuning.defaults(), Optional.empty());

        // Shields exist only because DamageEngine requires them. Every hit this harness fires uses
        // the internal-secondary ingress, which ADR-0027 routes past the bank because its source
        // cell is already inside the field, so no case depends on a shield's charge.
        shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        damage = new DamageEngine(
                world.directory(),
                world.state(),
                world.blocks(),
                registry,
                shields,
                shieldPower,
                ProductionMaterialCatalog.create(),
                DamageConfig.defaults(DamageTier.S),
                // Production composes DamageProtectionPolicies.productionDefault(), which fails
                // closed because no claim provider exists yet (ADR-0038 D5). Admission is not this
                // issue's subject: what these cases need is a committed plan to exist at all, so
                // they admit one the way every other damage test in this module does.
                ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                discovery.invalidations(),
                Optional.empty());

        emergencyCables = new EmergencyCableSystem(
                EmergencyCableTuning.defaults(), world.blocks(), damage::nextBlockPlanId);
        repairs = new RepairSystem(
                RepairTuning.defaults(),
                world.blocks(),
                registry,
                access,
                inventory,
                // Hazards are deliberately absent, and it is not an oversight worth hiding: no
                // production code path mints a SUPPRESS_HAZARD task at all today (HazardSystem
                // raises a DamageControlTaskKind, never a RepairKind), so composing HazardSystem
                // here would add a collaborator no case could reach through the repair loop.
                // RepairFamilyScenarioTest covers that family against the port directly.
                Optional.empty(),
                Optional.of(emergencyCables),
                Optional.of(new RepairCoolantPort() {
                    @Override
                    public boolean needsRepair(ShipHandle ship, ComponentKey component) {
                        return reactors.coolingDamaged(ship, component);
                    }

                    @Override
                    public boolean repair(ShipHandle ship, ComponentKey component, TickStamp tick) {
                        return reactors.repairCooling(ship, component).isAvailable();
                    }
                }),
                damage::nextBlockPlanId);

        // The listener graph VoidcraftBootstrap builds, in its order. A committed damage plan is
        // the only thing that tells atmosphere a hull opened and the only thing that tells the
        // repair system there is work, because damage commits its blocks without publishing a
        // structure event.
        world.blocks().addStructureListener(atmosphere);
        registry.addListener(atmosphere);
        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(reactors);
        damage.addCommitObserver(atmosphere);
        damage.addCommitObserver(repairs);
        world.lifecycle().addLifecycleListener(atmosphere);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(reactors);
        world.lifecycle().addLifecycleListener(atmosphereGas);
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(damage);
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

    /**
     * The same ship with a boom of plating {@code length} cells long run out from her starboard wall along {@code x},
     * settled.
     */
    static RepairIntegrationHarness settledShipWithBoom(int length) {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>(RepairShip.blocks());
        for (int i = 1; i <= length; i++) {
            blocks.put(boomCell(i), RepairShip.PLATING);
        }
        RepairIntegrationHarness harness = new RepairIntegrationHarness(blocks);
        harness.settle();
        return harness;
    }

    /** The boom's {@code i}th cell out from her wall, from 1. */
    static BlockCell boomCell(int i) {
        return new BlockCell(RepairShip.MAX_X + i, 1, 2);
    }

    /** Takes cells away as shots that mint no repair work would, and settles. */
    void shootAway(List<BlockCell> cells) {
        List<BlockMutation> removals = new ArrayList<>();
        for (BlockCell cell : cells) {
            removals.add(new BlockMutation.RemoveBlock(cell));
        }
        world.blocks().commit(new BlockMutationPlan(handle(), new PlanId(planIds.getAndIncrement()), removals))
                .orElseThrow();
        settle();
    }

    /** From here on cells further than {@code cells} beyond her blocks are not resident, as on a live server. */
    void residentWithinHullPlus(int cells) {
        world.residentWithinHullPlus(ship, cells);
    }

    /** The ship's current incarnation, which changes epoch across a lifecycle transition. */
    ShipHandle handle() {
        return world.handleOf(ship);
    }

    /** The ship's stable logical identity. */
    ShipKey shipKey() {
        return ship;
    }

    /** The ship's current world frame, for diagnostics. */
    Object frameOfShip() {
        return world.frameOf(ship);
    }

    /** Where a ship-local cell's centre sits in world space, for diagnostics. */
    Object impactPointOf(BlockCell cell) {
        return world.frameOf(ship).toWorld(cell.centreInModel());
    }

    /**
     * One whole server tick, in {@code VoidcraftBootstrap}'s phase order.
     *
     * <p>Deliberately absent, so that nothing here reads as an accidental omission: shields are
     * constructed but never driven (no case fires an external hit), {@code DecompressionSystem}
     * and {@code HazardSystem} are not composed, and replication and persistence have no phase.
     * Everything Issue #33's criteria actually name — discovery, compartment topology, gas, power
     * routing, allocation, reactor heat, damage, and repair — is present and in production's
     * order.
     */
    void step() {
        TickStamp tick = world.tick();

        // P0: reconcile the loaded set before any system reads it.
        world.reconcileLifecycle();

        // P2: block notifications reach discovery and the compartment mirror.
        discovery.processDiscovery(tick, DISCOVERY_CELL_BUDGET);
        atmosphere.applyStructureEvents(tick, ATMOSPHERE_CELL_BUDGET);

        // P3: transient reservations and bounded repair progress, before the solve decides.
        // Production's order exactly: repair advances, shields bind their frame, damage binds to
        // that same frame version, then the loads declare what they want.
        repairs.advance(tick);
        shields.bindActiveFrames(world.directory(), world.state(), tick);
        damage.beginTick(tick);
        atmosphereGas.declareDemand(handle(), tick);

        // P4: publish completed bounded topology jobs. Power first, as production publishes it.
        power.pumpTopology();
        atmosphere.pumpTopology();

        // P5: routing, allocation, heat. The allocation is handed straight to the repair system,
        // exactly as VoidcraftBootstrap hands it over, so a cable that spends its overload budget
        // burns out in this tick loop rather than only in a unit test's.
        allocation.solve(handle(), tick).ifPresent(repairs::observePowerOverload);
        reactors.step(handle(), tick);

        // P6: systems, against the watts they actually received.
        atmosphereGas.solve(handle(), tick);

        // P7: resolve queued hits into plans, committing nothing.
        damage.resolveQueued();

        // P8: commit. Damage commits first and its observers — the compartment mirror and the
        // repair system — learn about it there; repairs commit after, so a repair can never land
        // on the same tick as the hit that caused it.
        damage.commitResolved();
        repairs.commit(tick);
        repairs.expireEmergencyCables(tick);
        reactors.commitQueued(handle(), tick);
        // P8 again: classify cells the commits above dirtied, so a breach or a seal reaches this
        // same tick's mirror rather than waiting a tick for the next P2.
        atmosphere.applyStructureEvents(tick, ATMOSPHERE_CELL_BUDGET);
        discovery.processOwnership(tick, OWNERSHIP_COMPONENT_BUDGET);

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
     * Destroys one cell with a real committed hit, through the production damage ingress.
     *
     * <p>This is deliberately not a block edit plus a hand-written work order. The repair task,
     * its family, its replacement block, and its cause reference are all derived by
     * {@code RepairSystem.onDamageCommitted} from the committed {@code DamagePlan} — which is the
     * only way production ever mints one — and the compartment mirror learns about the hole from
     * the same plan through its own commit observer, so a hull case is sealing a real breach cell
     * rather than a plain hole.
     *
     * <p>The hit is a one-cell ray rather than a blast so a case can name exactly the cell it
     * means, with no collateral to reason about. It carries the external ingress because that is
     * the only one {@code DamageEngine.submit} accepts — an internal secondary is minted by the
     * pipeline itself from a destroyed volatile cell and cannot be authored from outside. The
     * fixture registers no shield emitter, so the bank holds no charge and the ray reaches the
     * hull; that is a property of the fixture, not a bypass.
     *
     * @param cell the ship-local cell at the centre of the blast
     * @param sequence a distinct request sequence
     */
    void destroy(BlockCell cell, long sequence) {
        destroyWithEnergy(cell, BLAST_ENERGY, sequence);
    }

    /** Destroys a cell with a named energy, for a case that needs to bound the collateral. */
    void destroyWithEnergy(BlockCell cell, int energy, long sequence) {
        long version = damage.boundFrameVersion(handle()).orElseThrow();
        damage.submit(DamageOrigin.SERVER, new DamageRequest(
                handle(),
                version,
                world.frameOf(ship).toWorld(cell.centreInModel()),
                world.frameOf(ship).toWorld(cell.centreInModel().plus(new ModelVector(0, 2, 0))),
                Optional.of(new WorldVector(1, 0, 0)),
                energy,
                NEUTRAL_FREQUENCY_DECI_GHZ,
                DamageKind.RAY,
                DamageIngress.PRIMARY,
                0,
                1,
                "test:hit:" + sequence,
                sequence)).orElseThrow();
        settle();
    }

    /**
     * The server-issued work order standing at one cell, resolved the way a click resolves it.
     *
     * <p>Production reaches a task through {@code RepairSystem.taskAt}, which filters by cell
     * <em>and</em> by the tool the actor is holding. Going through the same selector is what keeps
     * the tool-to-family binding ADR-0038 D2 relies on exercised at this level.
     *
     * @param cell the ship-local cell
     * @param kind the family whose tool the crew is carrying
     * @return the task, empty when that tool matches nothing there
     */
    Optional<RepairTask> repairTaskAt(BlockCell cell, RepairKind kind) {
        return repairs.taskAt(handle(), cell, toolFor(kind));
    }

    /** Any server-issued work order standing at one cell, whatever tool it needs. */
    Optional<RepairTask> anyRepairTaskAt(BlockCell cell) {
        return repairs.tasks(handle()).stream()
                .filter(task -> task.target() instanceof RepairTarget.Block block && block.cell().equals(cell))
                .findFirst();
    }

    /** The server-registered tool one repair family's recipe names. */
    static RepairToolId toolFor(RepairKind kind) {
        return RepairTuning.defaults().recipes().get(kind).tool();
    }

    /**
     * Runs one repair at a cell to completion through real ticks, then settles.
     *
     * @param cell the damaged cell
     * @param actionId a distinct action id for this crew member's click
     * @return the settled result
     */
    RepairResult repairAt(BlockCell cell, RepairKind kind, long actionId) {
        RepairTask task = repairTaskAt(cell, kind).orElseThrow(
                () -> new IllegalStateException("no " + kind + " task stands at " + cell));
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
    RepairResult beginRepairAt(BlockCell cell, RepairKind kind, long actionId) {
        RepairTask task = repairTaskAt(cell, kind).orElseThrow(
                () -> new IllegalStateException("no " + kind + " task stands at " + cell));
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
    int repairAndReadWattsOnCommitTick(BlockCell cell, RepairKind kind, long actionId, ComponentKey load) {
        RepairTask task = repairTaskAt(cell, kind).orElseThrow(
                () -> new IllegalStateException("no " + kind + " task stands at " + cell));
        RepairActionKey action = new RepairActionKey(CREW, actionId);
        RepairResult started = repairs.start(
                new RepairRequest(action, task.id(), task.target()), world.tick());
        if (started.status() == RepairStatus.REFUSED) {
            throw new IllegalStateException("the repair at " + cell + " was refused: " + started.fault());
        }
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
    /**
     * Why a load received less than it asked for, according to the last committed allocation.
     *
     * @param component the load
     * @return the shed reason, {@link PowerShedReason#NONE} when it was fully served or unknown
     */
    PowerShedReason shedReason(ComponentKey component) {
        return allocation.last(ship)
                .map(view -> {
                    PowerConsumerShare attached = view.attached().get(component);
                    if (attached != null) {
                        return attached.reason();
                    }
                    PowerConsumerShare node = view.consumers().get(PowerNodeId.ofComponent(component));
                    return node == null ? PowerShedReason.NONE : node.reason();
                })
                .orElse(PowerShedReason.NONE);
    }

    /**
     * Rewrites one power consumer's declared demand through the ordinary registry update.
     *
     * <p>Used to put a load <em>inside</em> a cable's rating, so the overload cases can be
     * compared against a cable that is genuinely not overloaded rather than against nothing.
     *
     * @param cell the consumer's cell
     * @param watts the new declared demand
     */
    void setConsumerDemand(BlockCell cell, int watts) {
        ComponentRecord record = componentAt(cell).orElseThrow();
        PowerLinkExtension link = (PowerLinkExtension) record.extension().orElseThrow();
        registry.update(
                record.key(),
                ship,
                record.revision(),
                record.health(),
                record.operatingState(),
                Optional.of(new PowerLinkExtension(
                        link.typeId(), watts, link.linkCapacity(), link.closed())),
                ComponentCause.FIXTURE,
                world.tick());
        settle();
    }

    /** Rated links the last allocation was asked for more watts than they can carry. */
    List<PowerLinkLoad> overloadedLinks() {
        return allocation.last(ship).map(PowerAllocationView::overloadedLinks).orElse(List.of());
    }

    /** Consecutive overloaded ticks the cable at one cell has taken. */
    int cableOverloadTicks(BlockCell cell) {
        return emergencyCables.overloadTicks(ship, cell);
    }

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
        Map<CompartmentId, CompartmentAtmosphereStatus> statuses = atmosphereGas.statuses(ship);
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
        private boolean stocked = true;

        /** Empties the crew's stores, the way an offline player or a missing item does. */
        void exhaust() {
            stocked = false;
        }

        /** Restocks, so a case can prove the same action succeeds once the material exists. */
        void restock() {
            stocked = true;
        }

        /** How many distinct actions have had material escrowed. */
        int reservedCount() {
            return reserved;
        }

        /** How many escrows were spent on a committed physical outcome. */
        int consumedCount() {
            return consumed;
        }

        /** How many escrows were returned to the crew. */
        int refundedCount() {
            return refunded;
        }

        @Override
        public Optional<RepairReservation> reserve(
                RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            if (!stocked) {
                return Optional.empty();
            }
            // FabricRepairInventory refuses unless this action's escrow is either absent or still
            // held; granting a second reservation after a consume would let a replayed action key
            // spend material twice, which is exactly the regression this stub must not hide.
            Boolean prior = held.putIfAbsent(action, Boolean.TRUE);
            if (prior == null) {
                reserved++;
                return Optional.of(new RepairReservation(action));
            }
            return Boolean.TRUE.equals(prior) ? Optional.of(new RepairReservation(action)) : Optional.empty();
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
