package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.sensor.ComponentTruthContributor;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.PhysicalTruthAssembler;
import dev.voidcraft.domain.sensor.SensorDiscoveryRules;
import dev.voidcraft.domain.sensor.SensorEnvironment;
import dev.voidcraft.domain.sensor.SensorPowerPort;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.sensor.SensorSweep;
import dev.voidcraft.domain.sensor.SensorSweepBudget;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.ShieldSnapshotSource;
import dev.voidcraft.domain.sensor.ShieldTruthContributor;
import dev.voidcraft.domain.sensor.ShipDirectorySensorWorldView;
import dev.voidcraft.domain.sensor.ShipEmissionSource;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.domain.sensor.SubsystemCatalog;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorContribution;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 6.3's structural scanner placed as a block through the fake Ship API, as
 * {@code SensorArrayPlacementIntegrationTest} places the search and survey arrays: the real block port emits the
 * mutations, bounded discovery authors the component, a real power topology serves it, and the authoritative sweep
 * reads it. The target, 100 m off, carries the only fixture-installed array.
 */
class StructuralScannerPlacementIntegrationTest {

    private static final BlockCell ARRAY_CELL = new BlockCell(8, 9, 8);
    private static final BlockCell CONDUIT_CELL = new BlockCell(8, 9, 9);
    private static final BlockCell GENERATOR_CELL = new BlockCell(8, 9, 10);
    private static final BlockFacing TOWARD_TARGET = BlockFacing.NORTH;
    private static final ComponentHealth HEALTHY = new ComponentHealth(100, 100);

    private FakeShipWorld world;
    private dev.voidcraft.model.ship.ShipKey observer;
    private dev.voidcraft.model.ship.ShipKey target;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private SensorSuiteIndex suites;
    private ShipDirectorySensorWorldView sensorWorld;
    private long plan = 1_330L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        observer = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        SensorTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(
                registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);

        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        SensorDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        world.suspend(observer);
        world.reload(observer);
        drainDiscovery();

        target = addTargetAlong(TOWARD_TARGET);
        registry.register(
                target,
                SensorTypes.SEARCH_ARRAY,
                new ComponentPlacement(new BlockCell(0, 0, 0), BlockFacingAxes.shipLocalAxis(TOWARD_TARGET)),
                HEALTHY,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(SensorTypes.SEARCH_ARRAY, SensorMode.FOCUSED)),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
        registry.register(
                target,
                PowerTypes.GENERATOR,
                new ComponentPlacement(new BlockCell(1, 0, 0), BlockFacingAxes.shipLocalAxis(BlockFacing.UP)),
                HEALTHY,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(
                        PowerTypes.GENERATOR, 50_000, PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true)),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
        suites = new SensorSuiteIndex(registry, SensorPowerPort.ofAllocation(allocation));
        sensorWorld = new ShipDirectorySensorWorldView(
                world.directory(),
                world.state(),
                new ShipEmissionSource(registry, ShieldSnapshotSource.NONE),
                ignored -> OptionalDouble.of(16.0));
    }

    @Test
    @DisplayName("a placed structural scanner is discovered with its own envelope and served its own 400 W")
    void placedScannerIsItsOwnSensor() {
        placePowered(SensorTypes.STRUCTURAL_SCANNER_BLOCK, TOWARD_TARGET);
        ComponentRecord scanner = arrayAt(ARRAY_CELL);
        assertEquals(SensorTypes.STRUCTURAL_SCANNER, scanner.typeId());
        assertEquals(BlockFacingAxes.shipLocalAxis(TOWARD_TARGET), scanner.placement().forward());
        var capability = SensorSuiteMath.arrayCapability(onlyContribution(scanner)).orElseThrow();
        assertEquals(400, capability.rangeMetres());
        assertEquals(30, capability.arcDegrees());
        assertEquals(ScanTier.DEEP, capability.bestTier());
        assertEquals(400, allocation.last(observer).orElseThrow().attached().get(scanner.key()).served(),
                "the scanner is an attached load served by its touching conduit");
    }

    @Test
    @DisplayName("held on a hull 100 m off, the placed scanner alone gives Science an analysis")
    void placedScannerAnalysesACloseHull() {
        placePowered(SensorTypes.STRUCTURAL_SCANNER_BLOCK, TOWARD_TARGET);
        ContactRecord science = scanForScience(SensorPowerPort.ofAllocation(allocation))
                .orElseThrow(() -> new AssertionError("target never acquired"));
        assertEquals(ScanTier.DEEP, science.tier());
    }

    @Test
    @DisplayName("an unpowered placed scanner sees nothing")
    void unpoweredScannerSeesNothing() {
        // Not touching any trunk: discovered, but no conduit serves it.
        commit(BlockMutation.SetBlock.oriented(ARRAY_CELL, SensorTypes.STRUCTURAL_SCANNER_BLOCK, TOWARD_TARGET));
        drainDiscovery();
        solvePower();
        assertFalse(SensorPowerPort.ofAllocation(allocation).powered(observer, arrayAt(ARRAY_CELL).key()));
        assertTrue(scanForScience(SensorPowerPort.ofAllocation(allocation)).isEmpty());
    }

    private dev.voidcraft.model.ship.ShipKey addTargetAlong(BlockFacing facing) {
        ShipFrame observerFrame = world.frameOf(observer);
        WorldPoint arrayOrigin = observerFrame.toWorld(new ModelPoint(
                ARRAY_CELL.x() + 0.5, ARRAY_CELL.y() + 0.5, ARRAY_CELL.z() + 0.5));
        WorldPoint targetOrigin = arrayOrigin.plus(observerFrame.toWorld(
                BlockFacingAxes.shipLocalAxis(facing)).scaled(100.0));
        return world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, targetOrigin, Rotation.IDENTITY, 1.0),
                new dev.voidcraft.model.ship.MassProperties(1_000.0, ModelPoint.ORIGIN),
                Map.of());
    }

    private void placePowered(dev.voidcraft.model.block.BlockTypeId type, BlockFacing facing) {
        // A reactor core, not the 64 W generator: the scanner draws 400 W.
        commit(
                new BlockMutation.SetBlock(GENERATOR_CELL, PowerTypes.REACTOR_CORE_BLOCK),
                new BlockMutation.SetBlock(CONDUIT_CELL, PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(ARRAY_CELL, type, facing));
        drainDiscovery();
        solvePower();
        assertTrue(SensorPowerPort.ofAllocation(allocation).powered(observer, arrayAt(ARRAY_CELL).key()),
                "the array adjacent to the generator/conduit trunk must receive its served watts");
    }

    private ComponentRecord arrayAt(BlockCell cell) {
        return registry.byCapability(observer, SensorTypes.SENSOR_ARRAY).stream()
                .filter(record -> record.placement().cell().equals(cell))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no sensor array at " + cell));
    }

    private SensorContribution onlyContribution(ComponentRecord record) {
        return suites.contributionsOf(observer, new dev.voidcraft.domain.sensor.SensorArrayRuntime()).stream()
                .filter(contribution -> contribution.key().equals(record.key()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no resolved contribution for " + record.key()));
    }

    private Optional<ContactRecord> scanForScience(SensorPowerPort sensorPower) {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        ObserverContext science = observer(1L, dev.voidcraft.model.station.StationRoles.SCIENCE);
        ledger.register(science);
        SensorSweep sweep = sweep(ledger, sensorPower);
        for (int pass = 0; pass < 800; pass++) {
            sweep.tick(world.tick());
            world.advanceTick();
        }
        return ledger.knowledgeOf(science.id()).orElseThrow().of(target);
    }

    private SensorSweep sweep(KnowledgeLedger ledger, SensorPowerPort sensorPower) {
        SensorSuiteIndex index = new SensorSuiteIndex(registry, sensorPower);
        ComponentTruthContributor components = new ComponentTruthContributor(registry, SubsystemCatalog.builtIn());
        return new SensorSweep(
                ledger,
                index,
                sensorWorld,
                PhysicalTruthAssembler.of(components, new ShieldTruthContributor(ShieldSnapshotSource.NONE)),
                components,
                new DiscoveredSubsystems(SensorSweepBudget.DEFAULT.analysedTargetsPerObserver()),
                new SpoofOverlay(),
                SensorEnvironment.CLEAR,
                SensorSweepBudget.DEFAULT,
                ScanThresholds.DEFAULT,
                dev.voidcraft.model.sensor.EmissionTuning.DEFAULT);
    }

    private ObserverContext observer(long id, dev.voidcraft.model.station.StationRole role) {
        return ObserverContext.seated(
                new ObserverId(id),
                new ActorKey(id),
                observer,
                role,
                0L,
                dev.voidcraft.model.station.StationPermissions.standard(),
                SharePolicy.CREW);
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                        world.handleOf(observer), new PlanId(plan++), List.of(mutations)))
                .orElseThrow();
    }

    private void solvePower() {
        for (int pass = 0; pass < 1_000; pass++) {
            var published = power.published(observer).orElse(null);
            if (published != null && !published.dirty() && !power.dirty(observer)) {
                allocation.solve(world.handleOf(observer), world.tick()).orElseThrow();
                return;
            }
            power.pumpTopology();
        }
        throw new AssertionError("placed-array power topology did not converge");
    }

    private void drainDiscovery() {
        int passes = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            if (++passes > 10_000) {
                throw new AssertionError("discovery did not converge");
            }
        }
    }
}
