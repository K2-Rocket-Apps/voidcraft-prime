package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.LifeSupportMath;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorPowerHeatMath;
import dev.voidcraft.model.tractor.TractorTuning;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Her grid, solved by the power system the game runs (ADR-0012, ADR-0016): the production discovery
 * rules author her components from her emitted blocks ({@link CoscoComponents}), the production
 * registry holds them, {@link PowerNetworkSystem} builds and publishes her topology under the tier
 * budget her size selects, and {@link PowerAllocationSystem} solves one tick with every load in her
 * drawing its rated watts at once.
 *
 * <p>What it proves: every one of her generators and conduits is one network; every powered component
 * and every door leaf touches that network, so the allocator attaches it; and her plants carry
 * everything at once — every engine and thruster, every gravity generator, sensor and camera, every
 * phaser array, beam and the spinal mount charging, every tube launching, every point-defense mount
 * engaging, every tractor emitter pulling at full strength and every life-support unit pumping — with
 * nothing shed. The shuttle bay's and hangars' great doors are the stated exception
 * ({@link CoscoSystems}).
 */
class CoscoPowerTest {

    private static final ShipKey SHIP = new ShipKey(0xC05C0L);

    /** Her components and the power systems over them, built once. */
    static final class Grid {
        final CoscoRaster raster;
        final ComponentRegistry registry;
        final PowerNetworkSystem power;
        final PowerAllocationSystem allocation;
        final ShipHandle handle;
        final List<ComponentRecord> records;
        final PowerPublishedView view;

        Grid(HullProfile profile) {
            this(profile, f -> true);
        }

        /**
         * Her grid with only some of her components: the rest never built, or lost.
         *
         * @param keep which of the components discovery authors from her blocks she has
         */
        Grid(HullProfile profile, java.util.function.Predicate<CoscoComponents.Found> keep) {
            raster = CoscoRaster.of(profile);
            registry = new ComponentRegistry(CoscoComponents.typeCatalog());
            PowerTopologyScheduler scheduler = new PowerTopologyScheduler(
                    List.of(PowerTopologyBudgets.tierS(), PowerTopologyBudgets.tierL(), PowerTopologyBudgets.tierM()),
                    SpanningForestEngine::new);
            power = new PowerNetworkSystem(registry, scheduler);
            allocation = new PowerAllocationSystem(registry, power);
            registry.addListener(power);
            registry.addListener(allocation);
            ShipHandle untracked = new ShipHandle(SHIP, ShipEpoch.INITIAL);
            ShipHandle discovered = new ShipHandle(SHIP, untracked.epoch().next());
            handle = new ShipHandle(SHIP, discovered.epoch().next());
            for (ShipLifecycleTransition t : List.of(
                    new ShipLifecycleTransition(untracked, discovered, ShipLifecycleState.UNTRACKED,
                            ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(0L)),
                    new ShipLifecycleTransition(discovered, handle, ShipLifecycleState.DISCOVERED,
                            ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(0L)))) {
                power.onLifecycleTransition(t);
                allocation.onLifecycleTransition(t);
            }
            records = CoscoComponents.register(registry, SHIP, found(profile).stream().filter(keep).toList());
            PowerPublishedView published = null;
            for (int i = 0; i < 10_000; i++) {
                published = power.published(SHIP).orElse(null);
                if (published != null && !published.dirty() && !power.dirty(SHIP)) {
                    break;
                }
                power.pumpTopology();
            }
            assertTrue(published != null && !published.dirty(), "her topology was published");
            view = published;
        }
    }

    private static final java.util.Map<HullProfile, Grid> GRIDS = new java.util.EnumMap<>(HullProfile.class);
    private static final java.util.Map<HullProfile, List<CoscoComponents.Found>> FOUND =
            new java.util.EnumMap<>(HullProfile.class);

    /** @return every component discovery authors from a hull's blocks, found once */
    static synchronized List<CoscoComponents.Found> found(HullProfile profile) {
        return FOUND.computeIfAbsent(profile, p -> List.copyOf(CoscoComponents.discover(CoscoRaster.of(p))));
    }

    static synchronized Grid grid(HullProfile profile) {
        return GRIDS.computeIfAbsent(profile, Grid::new);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void herGeneratorsAndConduitsAreOneNetwork(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        Grid g = grid(profile);
        long generators = g.records.stream().filter(r -> r.typeId().equals(PowerTypes.GENERATOR)).count();
        long conduits = g.records.stream().filter(r -> r.typeId().equals(PowerTypes.CONDUIT)).count();
        long ties = g.records.stream().filter(r -> r.typeId().equals(PowerTypes.BREAKER)).count();
        assertEquals(expect.reactorCores(), generators, "her capital cores: the plants' and the warp core's forty");
        assertTrue(conduits > expect.minConduits(), "she has a grid: " + conduits + " conduits");
        int zones = g.raster.hull.layout().zones().size();
        assertTrue(ties >= zones, "a cross-tie in every pressure zone: " + ties + " ties, " + zones + " zones");
        assertEquals(1, g.view.aggregates().size(), "with her cross-ties closed as discovery places them, every"
                + " generator, conduit and tie is one network: " + g.view.aggregates().size());
        PowerNetworkAggregates only = g.view.aggregates().values().iterator().next();
        assertEquals(generators + conduits + ties, only.nodeCount(), "no power block is left out of it");
        assertEquals(expect.reactorCores() * 4_096, only.generationCapacity(), "each capital core declares 4,096 W");
        assertTrue(g.view.isolated().isEmpty(), "no node is isolated: " + g.view.isolated().size());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyPoweredThingAndEveryDoorTouchesTheGrid(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        Grid g = grid(profile);
        Map<BlockCell, PowerNetworkId> cells = new HashMap<>();
        for (Map.Entry<PowerNodeId, PowerNodeContribution> e : g.view.contributions().entrySet()) {
            PowerNetworkId network = g.view.networkOf().get(e.getKey());
            if (network != null) {
                cells.put(e.getValue().cell(), network);
            }
        }
        CoscoLayout layout = g.raster.hull.layout();
        Map<String, Integer> checked = new TreeMap<>();
        List<String> unfed = new ArrayList<>();
        for (ComponentRecord r : g.records) {
            if (PowerTypes.isPowerType(r.typeId()) || !loadType(r)) {
                continue;
            }
            BlockCell c = r.placement().cell();
            if (r.typeId().equals(AtmosphereTypes.DOOR) && hullDoor(layout, c)) {
                continue;
            }
            checked.merge(r.typeId().path(), 1, Integer::sum);
            boolean touches = false;
            for (BlockCell n : List.of(c.offset(1, 0, 0), c.offset(-1, 0, 0), c.offset(0, 1, 0), c.offset(0, -1, 0),
                    c.offset(0, 0, 1), c.offset(0, 0, -1))) {
                touches |= cells.containsKey(n);
            }
            if (!touches) {
                unfed.add(r.typeId().path() + " at " + c);
            }
        }
        assertEquals(expect.unpoweredLeaves(), new java.util.TreeSet<>(unfed),
                "the powered things no conduit touches are exactly the leaves her plan names");
        assertTrue(checked.getOrDefault("atmosphere/door", 0) > expect.minDoors(),
                "her doors were checked: " + checked);
        assertTrue(checked.getOrDefault("thruster/lift_engine", 0) > expect.minLiftEngines(),
                "her engines were checked: " + checked);
        // The Lumen computer fit-out (ADR-0136): both computer cores, one on each bus, are among the things checked.
        assertEquals(2, checked.getOrDefault("computer/core", 0), "her computer cores were checked: " + checked);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void herPlantsCarryEveryLoadAtOnceWithNothingShed(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        Grid g = grid(profile);
        AtmosphereTuning atmosphere = AtmosphereTuning.defaults();
        int reserved = 0;
        for (ComponentRecord r : g.records) {
            int watts = 0;
            java.util.Optional<WeaponKind> weapon = WeaponTypes.kindOf(r.typeId());
            if (weapon.isPresent()) {
                watts = WeaponTuning.forKind(weapon.orElseThrow(), r.grade()).chargeRateWattsPerTick();
            } else if (TractorTypes.isEmitter(r.typeId())) {
                // Engaged at full strength at the end of its beam: the most an emitter asks for.
                TractorTuning tractor = TractorTypes.tuningOf(r.typeId()).orElseThrow();
                watts = TractorPowerHeatMath.demandWatts(tractor, 1_000, tractor.rangeMetres());
            } else if (r.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
                watts = LauncherTuning.forKind(MunitionKind.TORPEDO, r.grade()).launchPowerWatts();
            } else if (r.typeId().equals(PointDefenseTypes.MOUNT)) {
                watts = PointDefenseTuning.forGrade(r.grade()).engagementPowerWatts();
            } else if (r.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)) {
                watts = LifeSupportMath.wattsFor(atmosphere, r.grade());
            }
            if (watts > 0) {
                assertTrue(g.allocation.reserveTransient(g.handle, r.key(), watts).isAvailable(), r.typeId() + "");
                reserved += watts;
            }
        }
        PowerAllocationView solved = g.allocation.solve(g.handle, new TickStamp(2L)).orElseThrow();
        long demand = 0;
        long served = 0;
        List<String> shed = new ArrayList<>();
        for (Map.Entry<ComponentKey, PowerConsumerShare> e : solved.attached().entrySet()) {
            demand += e.getValue().demand();
            served += e.getValue().served();
            if (e.getValue().served() < e.getValue().demand() && shed.size() < 10) {
                shed.add(e.getKey() + " " + e.getValue());
            }
        }
        int capacity = g.view.aggregates().values().iterator().next().generationCapacity();
        assertTrue(shed.isEmpty(), "loads shed with " + demand + " W asked of " + capacity + " W: " + shed);
        assertEquals(0, solved.isolatedDemand(), "no load is isolated from her grid");
        assertEquals(demand, served, "every watt asked for is served");
        assertTrue(reserved > 50_000, "the combat loads were really asked for: " + reserved + " W");
        assertTrue(capacity > demand, "her plants (" + capacity + " W) are rated above everything at once ("
                + demand + " W)");
        // A door moves 32 at a time at most (ADR-0035), well inside what is left over.
        assertTrue(capacity - demand > 32 * DecompressionTuning.defaults().bulkheadMotorWatts(),
                "headroom for a full batch of door motors");
    }

    private static boolean loadType(ComponentRecord r) {
        String path = r.typeId().path();
        return path.startsWith("thruster/") || path.startsWith("weapon/") || path.startsWith("launcher/mount")
                || path.startsWith("pointdefense/") || path.startsWith("sensor/") || path.startsWith("shield/")
                || path.equals("atmosphere/life_support") || path.equals("atmosphere/door")
                || path.equals("atmosphere/airlock_controller") || path.startsWith("gravity/")
                || path.startsWith("viewscreen/") || path.startsWith("tractor/") || path.startsWith("computer/");
    }

    private static boolean hullDoor(CoscoLayout layout, BlockCell c) {
        for (BlockRegion door : layout.hullDoors) {
            if (CoscoLayout.contains(door, c.x(), c.y(), c.z())) {
                return true;
            }
        }
        return false;
    }
}
