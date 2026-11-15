package dev.voidcraft.replication.systems;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.atmosphere.fixture.HullFixtureWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Real authoritative systems for one or more hulls, wired the way the server wires them, so the ship
 * systems projector is exercised against the registry, topology, allocator, reactor, shield and
 * damage state it reads in production rather than against doubles of them.
 */
final class ShipSystemsFixture {

    static final ModelVector UP = new ModelVector(0, 1, 0);
    static final BlockTypeId PLATING = new BlockTypeId("voidcraft", "hull_plating");

    final ComponentRegistry components;
    final PowerNetworkSystem power;
    final PowerAllocationSystem allocation;
    final ReactorThermalSystem reactors;
    final ShieldSystem shields;
    final HullFixtureWorld world = new HullFixtureWorld();
    final CompartmentTopologySystem topology;
    final CompartmentAtmosphereSystem atmosphere;
    final DamageState damage = new DamageState(DamageRuntimeConfig.defaults());
    final Map<ShipKey, List<BlockCell>> breaches = new HashMap<>();
    /** What stands in a cell now, where a test has said; a cell it has not named reads as unknown. */
    final Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
    /** When set, the allocation every projection reads instead of the solver's. */
    Function<ShipKey, Optional<PowerAllocationView>> allocationOverride;
    int allocationReads;
    private long tick = 1L;

    ShipSystemsFixture() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        components = new ComponentRegistry(catalog);
        power = new PowerNetworkSystem(
                components, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(components, power);
        reactors = new ReactorThermalSystem(components, power, allocation, ReactorTuning.defaults(), Optional.empty());
        allocation.governGeneration(reactors);
        components.addListener(power);
        components.addListener(allocation);
        components.addListener(reactors);
        shields = new ShieldSystem(components, Optional.empty());
        topology = new CompartmentTopologySystem(
                new CompartmentTopologyScheduler(CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new),
                ProductionSealCatalog.create(), world, components);
        atmosphere = new CompartmentAtmosphereSystem(
                topology, components, allocation, AtmosphereTuning.defaults(), Optional.empty());
        world.addStructureListener(topology);
        world.addLifecycleListener(topology);
        world.addLifecycleListener(atmosphere);
    }

    ShipSystemsSources sources() {
        return new ShipSystemsSources(
                components, shields, power,
                ship -> {
                    allocationReads++;
                    return allocationOverride != null ? allocationOverride.apply(ship) : allocation.last(ship);
                },
                reactors, atmosphere, this::published,
                new ShipSystemsSources.BreachSource() {
                    @Override
                    public List<BlockCell> first(ShipKey ship, int limit) {
                        List<BlockCell> all = breaches.getOrDefault(ship, List.of());
                        return List.copyOf(all.subList(0, Math.min(limit, all.size())));
                    }

                    @Override
                    public int count(ShipKey ship) {
                        return breaches.getOrDefault(ship, List.of()).size();
                    }
                },
                (ship, cell) -> Optional.ofNullable(blocks.get(cell)),
                damage,
                ship -> 0,
                defense);
    }

    /** ADR-0158: what the hull field system reports, where a test has said; none by default. */
    ShipSystemsSources.DefenseSource defense = ShipSystemsSources.DefenseSource.NONE;

    Optional<CompartmentPublishedView> published(ShipKey ship) {
        return topology.published(ship);
    }

    /** Admits a hull to the power systems, as the lifecycle does when it activates. */
    ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        for (var listener : List.<java.util.function.Consumer<ShipLifecycleTransition>>of(
                power::onLifecycleTransition, allocation::onLifecycleTransition, reactors::onLifecycleTransition)) {
            listener.accept(new ShipLifecycleTransition(
                    untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
            listener.accept(new ShipLifecycleTransition(
                    discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                    LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        }
        return ship;
    }

    ComponentRecord register(ShipKey ship, ComponentTypeId type, BlockCell cell, int declared) {
        return components.register(
                ship, type, new ComponentPlacement(cell, UP), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, Optional.of(new PowerLinkExtension(type, declared, 16, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
    }

    /** A component of an explicit class, as the graded power blocks author them. */
    ComponentRecord registerGraded(
            ShipKey ship, ComponentTypeId type, ComponentGrade grade, BlockCell cell, int declared) {
        return components.registerGraded(
                ship, type, grade, new ComponentPlacement(cell, UP), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, declared, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
    }

    /** One P5 tick for a ship: the topology converges, the allocator solves, the reactors step and commit. */
    void tickPower(ShipKey ship) {
        solvePower(ship);
        ShipHandle handle = new ShipHandle(ship, power.scheduler().epoch(ship));
        TickStamp stamp = stamp();
        reactors.step(handle, stamp);
        reactors.commitQueued(handle, stamp);
    }

    ComponentRecord hurt(ComponentRecord record, int health, ComponentOperatingState state) {
        ComponentRecord current = components.get(record.key(), record.ship()).orElseThrow();
        return components.update(
                current.key(), current.ship(), current.revision(), new ComponentHealth(health, 100), state,
                current.extension(), ComponentCause.DAMAGE, stamp()).orElseThrow();
    }

    /** Converges the power topology and commits one allocation. */
    void solvePower(ShipKey ship) {
        for (int i = 0; i < 1_000 && (power.dirty(ship) || power.published(ship).map(v -> v.dirty()).orElse(true));
                i++) {
            power.pumpTopology();
        }
        allocation.solve(new ShipHandle(ship, power.scheduler().epoch(ship)), stamp()).orElseThrow();
    }

    /** Leaves {@code remaining} of 100 integrity on each cell, as the damage engine's commit does. */
    void damage(ShipKey ship, List<BlockCell> cells, List<Integer> remaining) {
        List<BlockIntegrityChange> changes = new ArrayList<>();
        for (int i = 0; i < cells.size(); i++) {
            changes.add(new BlockIntegrityChange(cells.get(i), PLATING, 100, 100, remaining.get(i)));
        }
        damage.applyIntegrity(ship, changes);
    }

    /**
     * Builds a sealed box of hull plating around one hollow room, registers it with the topology and
     * the gas simulation, and settles both, as {@code AtmosphereProjectorTest} does.
     */
    void sealedBox(ShipKey ship, BlockCell corner, int width, int height, int depth) {
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL.next());
        world.placeBox(ship, corner, width, height, depth, AtmosphereTypes.HULL_PLATING);
        world.setExtent(ship, BlockRegion.between(corner,
                new BlockCell(corner.x() + width - 1, corner.y() + height - 1, corner.z() + depth - 1)));
        topology.register(handle, stamp());
        atmosphere.onLifecycleTransition(new ShipLifecycleTransition(
                new ShipHandle(ship, ShipEpoch.INITIAL), handle, ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        for (int pass = 0; pass < 256; pass++) {
            topology.applyStructureEvents(stamp(), 4_096);
            topology.pumpTopology();
            if (!topology.dirty(ship)) {
                atmosphere.solve(handle, stamp());
                return;
            }
        }
        throw new IllegalStateException("topology did not settle");
    }

    /** The fixture's current tick, without advancing it. */
    long clock() {
        return tick;
    }

    TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
