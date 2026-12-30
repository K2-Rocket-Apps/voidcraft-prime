package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import dev.voidcraft.domain.sensor.SensorSweepResult;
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
import dev.voidcraft.model.sensor.KnowledgeField;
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
 * Issue #133's placed-array contract through the fake Ship API.
 *
 * <p>This is deliberately an integration suite rather than a second set of discovery-rule unit
 * tests. It makes the real fake block port emit mutations, drains bounded discovery, publishes a
 * real power topology, solves allocation, and feeds the discovered records to the authoritative
 * sensor sweep. The only fixture-installed array is the target's deliberately bright transmitter;
 * the subject under test is always a placed search or survey block.
 */
class SensorArrayPlacementIntegrationTest {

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
    @DisplayName("placed search and survey arrays produce their different configured in-game envelopes")
    void placedArraysProduceTheirDifferentConfiguredEnvelopes() {
        placePowered(SensorTypes.SEARCH_ARRAY_BLOCK, TOWARD_TARGET);
        ComponentRecord search = arrayAt(ARRAY_CELL);
        SensorContribution searchContribution = onlyContribution(search);
        assertEquals(SensorTypes.SEARCH_TUNING.baseRangeMetres(),
                SensorSuiteMath.arrayCapability(searchContribution).orElseThrow().rangeMetres());
        assertEquals(SensorTypes.SEARCH_TUNING.baseArcDegrees(),
                SensorSuiteMath.arrayCapability(searchContribution).orElseThrow().arcDegrees());
        assertEquals(ScanTier.BETTER,
                SensorSuiteMath.arrayCapability(searchContribution).orElseThrow().bestTier());

        ContactRecord searchContact = scanUntilContact(SensorPowerPort.ofAllocation(allocation));
        assertEquals(ScanTier.BETTER, searchContact.tier(),
                "the placed search array must never invent the survey array's analysis depth");

        replaceArray(SensorTypes.SURVEY_ARRAY_BLOCK, TOWARD_TARGET);
        ComponentRecord survey = arrayAt(ARRAY_CELL);
        SensorContribution surveyContribution = onlyContribution(survey);
        assertEquals(SensorTypes.SURVEY_TUNING.baseRangeMetres(),
                SensorSuiteMath.arrayCapability(surveyContribution).orElseThrow().rangeMetres());
        assertEquals(SensorTypes.SURVEY_TUNING.baseArcDegrees(),
                SensorSuiteMath.arrayCapability(surveyContribution).orElseThrow().arcDegrees());
        assertEquals(ScanTier.DEEP,
                SensorSuiteMath.arrayCapability(surveyContribution).orElseThrow().bestTier());

        ScanPair surveyScan = scanForBothObservers(SensorPowerPort.ofAllocation(allocation));
        assertEquals(ScanTier.DEEP, surveyScan.science().tier(),
                "the placed survey array is the installed hardware that earns analysis");
        assertTrue(valuesOf(surveyScan.science(), KnowledgeField.SUBSYSTEM_INVENTORY).size() > 0,
                "Science receives the already-approved deep physical inventory");
        assertEquals(valuesOf(surveyScan.science(), KnowledgeField.SUBSYSTEM_INVENTORY),
                valuesOf(surveyScan.tactical(), KnowledgeField.SUBSYSTEM_INVENTORY),
                "Tactical earns the same deep inventory as Science");
        assertTrue(valuesOf(surveyScan.helm(), KnowledgeField.SUBSYSTEM_INVENTORY).isEmpty(),
                "the shared sweep grants no inventory to Helm");
    }

    @Test
    @DisplayName("two face-adjacent placed arrays both receive their continuous allocated load")
    void adjacentPlacedArraysBothReceivePower() {
        BlockCell surveyCell = new BlockCell(CONDUIT_CELL.x() + 1, CONDUIT_CELL.y(), CONDUIT_CELL.z());
        commit(
                new BlockMutation.SetBlock(GENERATOR_CELL, PowerTypes.REACTOR_CORE_BLOCK),
                new BlockMutation.SetBlock(CONDUIT_CELL, PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(ARRAY_CELL, SensorTypes.SEARCH_ARRAY_BLOCK, TOWARD_TARGET),
                BlockMutation.SetBlock.oriented(surveyCell, SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.EAST));
        drainDiscovery();
        solvePower();

        ComponentRecord search = arrayAt(ARRAY_CELL);
        ComponentRecord survey = arrayAt(surveyCell);
        var allocated = allocation.last(observer).orElseThrow();
        assertEquals(SensorTypes.SEARCH_TUNING.powerDrawWatts(),
                allocated.attached().get(search.key()).served(),
                "the search dish must be an attached load served by its touching conduit");
        assertEquals(SensorTypes.SURVEY_TUNING.powerDrawWatts(),
                allocated.attached().get(survey.key()).served(),
                "the survey dish must be an attached load served by its touching conduit");
        assertTrue(SensorPowerPort.ofAllocation(allocation).powered(observer, search.key()));
        assertTrue(SensorPowerPort.ofAllocation(allocation).powered(observer, survey.key()));
    }

    @Test
    @DisplayName("a placed array only detects within its faced boresight, then returns nothing when unpowered")
    void facingAndPowerBothDecideWhetherThePlacedArraySenses() {
        placePowered(SensorTypes.SEARCH_ARRAY_BLOCK, TOWARD_TARGET);
        assertFalse(scanOneTick(SensorPowerPort.ofAllocation(allocation)).returnsProduced() == 0,
                "the target sits on the placed array's facing-derived boresight");

        world.placeOriented(observer, ARRAY_CELL, SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        drainDiscovery();
        solvePower();
        ComponentRecord reversed = arrayAt(ARRAY_CELL);
        assertEquals(BlockFacingAxes.shipLocalAxis(BlockFacing.SOUTH), reversed.placement().forward());
        assertEquals(0, scanOneTick(SensorPowerPort.ofAllocation(allocation)).returnsProduced(),
                "turning the block away changes the real sweep arc, rather than merely its model");

        commit(new BlockMutation.RemoveBlock(CONDUIT_CELL));
        drainDiscovery();
        solvePower();
        assertFalse(SensorPowerPort.ofAllocation(allocation).powered(observer, reversed.key()),
                "a disconnected placed array must be reported unpowered by the allocation result");
        assertTrue(suites.contributionsOf(observer, new dev.voidcraft.domain.sensor.SensorArrayRuntime())
                        .stream().noneMatch(SensorSuiteMath::contributes),
                "a power-starved array must not contribute a capability to a new sweep");
    }

    @Test
    @DisplayName("the placed cell changes range from the same facing-derived boresight")
    void placementCellIsPartOfTheRealSensorGeometry() {
        WorldPoint arrayOrigin = world.frameOf(observer).toWorld(new ModelPoint(
                ARRAY_CELL.x() + 0.5, ARRAY_CELL.y() + 0.5, ARRAY_CELL.z() + 0.5));
        world.reposition(target, arrayOrigin.plus(world.frameOf(observer).toWorld(
                BlockFacingAxes.shipLocalAxis(TOWARD_TARGET)).scaled(1_127.0)), Rotation.IDENTITY);
        world.placeOriented(observer, ARRAY_CELL, SensorTypes.SEARCH_ARRAY_BLOCK, TOWARD_TARGET);
        drainDiscovery();
        assertTrue(scanOneTick(SensorPowerPort.ALWAYS_POWERED).returnsProduced() > 0,
                "the array's own cell centre is within this target's configured acquisition envelope");

        BlockCell farther = new BlockCell(ARRAY_CELL.x(), ARRAY_CELL.y(), ARRAY_CELL.z() + 2);
        commit(
                new BlockMutation.RemoveBlock(ARRAY_CELL),
                BlockMutation.SetBlock.oriented(farther, SensorTypes.SEARCH_ARRAY_BLOCK, TOWARD_TARGET));
        drainDiscovery();
        assertEquals(0, scanOneTick(SensorPowerPort.ALWAYS_POWERED).returnsProduced(),
                "moving the dish two ship-local metres crosses the same operational envelope");
    }

    @Test
    @DisplayName("a broken array is removed, degrades sensing, and reload preserves an intact array identity")
    void breakAndReloadFollowTheBlock() {
        placePowered(SensorTypes.SURVEY_ARRAY_BLOCK, TOWARD_TARGET);
        ComponentRecord placed = arrayAt(ARRAY_CELL);
        assertEquals(ScanTier.DEEP, scanUntilContact(SensorPowerPort.ofAllocation(allocation)).tier());

        world.suspend(observer);
        world.reload(observer);
        drainDiscovery();
        ComponentRecord reloaded = arrayAt(ARRAY_CELL);
        assertEquals(placed.key(), reloaded.key(), "revalidation must not mint a second component");

        commit(new BlockMutation.RemoveBlock(ARRAY_CELL));
        drainDiscovery();
        solvePower();
        assertTrue(registry.byCapability(observer, SensorTypes.SENSOR_ARRAY).isEmpty(),
                "destroying the physical block must remove the sensor component");
        assertFalse(registry.get(placed.key(), observer).isAvailable());
        assertEquals(0, scanOneTick(SensorPowerPort.ofAllocation(allocation)).returnsProduced(),
                "the next authoritative sweep must degrade instead of retaining the destroyed dish");
    }

    @Test
    @DisplayName("a block-built array matches a fixture-installed array's contact confidence and depth")
    void blockBuiltMatchesTheFixtureOracle() {
        placePowered(SensorTypes.SURVEY_ARRAY_BLOCK, TOWARD_TARGET);
        ComponentRecord built = arrayAt(ARRAY_CELL);
        ContactRecord builtContact = scanUntilContact(SensorPowerPort.ofAllocation(allocation));

        commit(new BlockMutation.RemoveBlock(ARRAY_CELL));
        drainDiscovery();
        registry.register(
                observer,
                SensorTypes.SURVEY_ARRAY,
                built.placement(),
                built.health(),
                built.operatingState(),
                built.extension(),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
        ContactRecord fixtureContact = scanUntilContact(SensorPowerPort.ALWAYS_POWERED);

        assertEquals(builtContact.tier(), fixtureContact.tier());
        assertEquals(builtContact.confidence(), fixtureContact.confidence());
        assertEquals(builtContact.observedTier(), fixtureContact.observedTier());
        assertNotEquals(built.key(), registry.byCapability(observer, SensorTypes.SENSOR_ARRAY).get(0).key(),
                "the comparison uses a separately authored fixture component, not the removed block record");
    }

    private dev.voidcraft.model.ship.ShipKey addTargetAlong(BlockFacing facing) {
        ShipFrame observerFrame = world.frameOf(observer);
        WorldPoint arrayOrigin = observerFrame.toWorld(new ModelPoint(
                ARRAY_CELL.x() + 0.5, ARRAY_CELL.y() + 0.5, ARRAY_CELL.z() + 0.5));
        WorldPoint targetOrigin = arrayOrigin.plus(observerFrame.toWorld(
                BlockFacingAxes.shipLocalAxis(facing)).scaled(200.0));
        return world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, targetOrigin, Rotation.IDENTITY, 1.0),
                new dev.voidcraft.model.ship.MassProperties(1_000.0, ModelPoint.ORIGIN),
                Map.of());
    }

    private void placePowered(dev.voidcraft.model.block.BlockTypeId type, BlockFacing facing) {
        commit(
                new BlockMutation.SetBlock(GENERATOR_CELL, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT_CELL, PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(ARRAY_CELL, type, facing));
        drainDiscovery();
        solvePower();
        assertTrue(SensorPowerPort.ofAllocation(allocation).powered(observer, arrayAt(ARRAY_CELL).key()),
                "the array adjacent to the generator/conduit trunk must receive its served watts");
    }

    private void replaceArray(dev.voidcraft.model.block.BlockTypeId type, BlockFacing facing) {
        commit(BlockMutation.SetBlock.oriented(ARRAY_CELL, type, facing));
        drainDiscovery();
        solvePower();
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

    private ContactRecord scanUntilContact(SensorPowerPort sensorPower) {
        return scanForBothObservers(sensorPower).science();
    }

    private ScanPair scanForBothObservers(SensorPowerPort sensorPower) {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        ObserverContext science = observer(1L, dev.voidcraft.model.station.StationRoles.SCIENCE);
        ObserverContext tactical = observer(2L, dev.voidcraft.model.station.StationRoles.TACTICAL);
        ledger.register(science);
        ledger.register(tactical);
        ObserverContext helm = observer(3L, dev.voidcraft.model.station.StationRoles.HELM);
        ledger.register(helm);
        SensorSweep sweep = sweep(ledger, sensorPower);
        for (int pass = 0; pass < 800; pass++) {
            sweep.tick(world.tick());
            world.advanceTick();
        }
        return new ScanPair(contactOf(ledger, science.id()), contactOf(ledger, tactical.id()),
                contactOf(ledger, helm.id()));
    }

    private SensorSweepResult scanOneTick(SensorPowerPort sensorPower) {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        ledger.register(observer(1L, dev.voidcraft.model.station.StationRoles.SCIENCE));
        SensorSweepResult result = sweep(ledger, sensorPower).tick(world.tick());
        world.advanceTick();
        return result;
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

    private ContactRecord contactOf(KnowledgeLedger ledger, ObserverId observerId) {
        return ledger.knowledgeOf(observerId).orElseThrow()
                .of(target).orElseThrow(() -> new AssertionError("target never acquired"));
    }

    private static List<dev.voidcraft.model.sensor.DisclosedValue> valuesOf(
            ContactRecord record, KnowledgeField field) {
        return record.believed().stream()
                .filter(value -> value.field() == field)
                .map(dev.voidcraft.domain.sensor.BelievedField::value)
                .toList();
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

    private record ScanPair(ContactRecord science, ContactRecord tactical, ContactRecord helm) {
    }
}
