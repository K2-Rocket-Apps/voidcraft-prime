package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import dev.voidcraft.model.atmosphere.CompartmentGasRecord;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionEntityCategory;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionEntitySnapshot;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecompressionSystemTest {

    private static final ShipKey SHIP = new ShipKey(30L);
    private static final CompartmentId A = new CompartmentId(1L);
    private static final CompartmentId B = new CompartmentId(2L);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerNetworkSystem powerTopology;
    private PowerAllocationSystem allocation;
    private AtmosphereTopologyStub topology;
    private CompartmentAtmosphereSystem gas;
    private FakeEntities entities;
    private FixedStatePort state;
    private DecompressionSystem system;
    private ShipHandle handle;
    private long tick;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        AtmosphereTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        powerTopology = new PowerNetworkSystem(
                registry,
                new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, powerTopology, Optional.empty());
        registry.addListener(powerTopology);
        registry.addListener(allocation);
        topology = new AtmosphereTopologyStub();
        gas = new CompartmentAtmosphereSystem(
                topology,
                registry,
                allocation,
                dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults(),
                Optional.empty());
        entities = new FakeEntities();
        state = new FixedStatePort(new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2.0),
                1.0));
        system = new DecompressionSystem(
                registry,
                topology,
                this::mutateDoor,
                gas,
                allocation,
                state,
                entities,
                DecompressionTuning.defaults());
        admit();
    }

    @Test
    @DisplayName("a real breach pulls only the high-pressure room toward its geometry in a rotated frame")
    void breachEffectUsesGeometryAndFrame() {
        publishBreach();
        entities.snapshots.add(entity(1L, new ModelPoint(3.5, 0.5, 0.5), 80.0, false));

        DecompressionShipView view = step();

        assertEquals(1, view.sources().size());
        assertEquals(new ModelPoint(5.5, 0.5, 0.5), view.sources().get(0).position());
        assertEquals(1, view.entityEffects().size());
        assertTrue(view.entityEffects().get(0).velocityChangeModel().x() > 0.0);
        assertEquals(0.0, entities.appliedWorld.get(0).x(), 1.0e-9);
        assertTrue(entities.appliedWorld.get(0).z() < 0.0,
                "the ship-local +x pull rotates onto world -z");
    }

    @Test
    @DisplayName("a translated moving frame places the bounded world query at the real breach")
    void translatedFramePlacesTheWorldQuery() {
        state.frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                new WorldPoint(100.0, 20.0, -30.0),
                Rotation.IDENTITY,
                1.0);
        publishBreach();

        step();

        assertEquals(new WorldPoint(105.5, 20.5, -29.5),
                entities.queriedWorldSources.get(0));
    }

    @Test
    @DisplayName("multiple breaches aggregate into one capped application per entity")
    void multipleBreachesAggregateOnce() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .breachedRoom(A, 64, cell(0), cell(3))
                .breachAt(cell(5), A)
                .breachAt(cell(6), A)
                .build());
        installNominalRoom();
        entities.snapshots.add(entity(1L, new ModelPoint(3.5, 0.5, 0.5), 0.25, false));

        DecompressionShipView view = step();

        assertEquals(2, view.sources().size());
        assertEquals(1, view.entityEffects().size());
        assertEquals(2, view.entityEffects().get(0).contributingSources());
        assertTrue(view.entityEffects().get(0).velocityChangeModel().length()
                <= DecompressionTuning.defaults()
                        .maximumAggregateVelocityChangeMetresPerSecond());
        assertEquals(1, entities.appliedWorld.size());
    }

    @Test
    @DisplayName("a dense breach query reports its cap and applies at most the candidate budget")
    void denseEntityQueryIsBoundedAndReported() {
        publishBreach();
        for (int index = 0; index < 200; index++) {
            entities.snapshots.add(entity(
                    index + 1L, new ModelPoint(3.5, 0.5, 0.5), 80.0, false));
        }

        DecompressionShipView view = step();

        assertEquals(DecompressionTuning.defaults().maximumCandidatesPerSource(),
                view.candidatesExamined());
        assertEquals(DecompressionTuning.defaults().maximumCandidatesPerSource(),
                view.entityEffects().size());
        assertTrue(view.entityBudgetExhausted());
        System.out.println("issue-30 entity-density candidates=" + view.candidatesExamined()
                + " applied=" + view.entityEffects().size()
                + " capped=" + view.entityBudgetExhausted());
    }

    @Test
    @DisplayName("multi-breach benchmark stops at the configured source and task budgets")
    void breachBurstWorkIsBounded() {
        AtmosphereTopologyStub.Builder builder = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .breachedRoom(A, 64, cell(0), cell(3));
        for (int index = 0; index < 80; index++) {
            builder.breachAt(cell(5 + index), A);
        }
        topology.publish(SHIP, builder.build());
        installNominalRoom();

        long started = System.nanoTime();
        DecompressionShipView view = step();
        long elapsed = System.nanoTime() - started;

        assertEquals(DecompressionTuning.defaults().maximumSourcesPerShip(),
                view.sources().size());
        assertEquals(DecompressionTuning.defaults().maximumSourcesPerShip(),
                view.tasks().size());
        assertTrue(view.sourceBudgetExhausted());
        System.out.println("issue-30 breach-burst input=80 retained=" + view.sources().size()
                + " tasks=" + view.tasks().size() + " elapsedNs=" + elapsed);
    }

    @Test
    @DisplayName("source overflow rotates so later hazards are admitted on the next tick")
    void breachBurstAdmissionIsFair() {
        AtmosphereTopologyStub.Builder builder = new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .breachedRoom(A, 64, cell(0), cell(3));
        for (int index = 0; index < 80; index++) {
            builder.breachAt(cell(5 + index), A);
        }
        topology.publish(SHIP, builder.build());
        installNominalRoom();

        Set<Long> first = step().sources().stream()
                .map(source -> source.connection().value())
                .collect(Collectors.toSet());
        DecompressionShipView next = step();
        Set<Long> second = next.sources().stream()
                .map(source -> source.connection().value())
                .collect(Collectors.toSet());

        assertEquals(32, first.size());
        assertEquals(32, second.size());
        assertTrue(first.stream().noneMatch(second::contains));
        assertTrue(next.sourceBudgetExhausted());
    }

    @Test
    @DisplayName("an entity in the low-pressure room receives no pull from the high side")
    void lowPressureRoomGetsNoEffect() {
        publishBulkhead(true);
        entities.snapshots.add(entity(1L, new ModelPoint(8.5, 0.5, 0.5), 80.0, false));
        assertTrue(step().entityEffects().isEmpty());
    }

    @Test
    @DisplayName("an automatic bulkhead waits for power, then closes and preserves automatic policy")
    void poweredAutomaticBulkheadCloses() {
        publishBulkhead(true);
        ComponentRecord door = registerDoor(new DoorExtension(true, DoorControlMode.AUTOMATIC));
        registerPower(PowerTypes.GENERATOR, cell(6), 256);

        DecompressionShipView first = step();
        assertEquals(BulkheadOutcome.UNPOWERED, first.bulkheads().get(0).outcome());
        assertTrue(currentDoor(door.key()).open());

        DecompressionShipView second = step();
        assertEquals(BulkheadOutcome.AUTOMATIC_CLOSED, second.bulkheads().get(0).outcome());
        assertFalse(currentDoor(door.key()).open());
        assertEquals(DoorControlMode.AUTOMATIC, currentDoor(door.key()).controlMode());
        assertTrue(step().bulkheads().isEmpty(),
                "a repeated trigger cannot move an already closed bulkhead");
        assertFalse(currentDoor(door.key()).open());
    }

    @Test
    @DisplayName("obstruction is a named failure and automatic recovery retries on the next tick")
    void obstructionAndRecovery() {
        publishBulkhead(true);
        ComponentRecord door = registerDoor(new DoorExtension(true, DoorControlMode.AUTOMATIC));
        registerPower(PowerTypes.GENERATOR, cell(6), 256);
        entities.bulkheadObstructed = true;

        step();
        DecompressionShipView blocked = step();
        assertEquals(BulkheadOutcome.OBSTRUCTED, blocked.bulkheads().get(0).outcome());
        assertTrue(currentDoor(door.key()).open());

        entities.bulkheadObstructed = false;
        DecompressionShipView recovered = step();
        assertEquals(BulkheadOutcome.AUTOMATIC_CLOSED, recovered.bulkheads().get(0).outcome());
        assertFalse(currentDoor(door.key()).open());
    }

    @Test
    @DisplayName("a destroyed automatic door fails safely and emits a repair task")
    void damagedBulkheadFails() {
        publishBulkhead(true);
        ComponentRecord door = registerDoor(new DoorExtension(true, DoorControlMode.AUTOMATIC));
        destroy(door);

        DecompressionShipView view = step();

        assertEquals(BulkheadOutcome.DAMAGED, view.bulkheads().get(0).outcome());
        assertTrue(view.tasks().stream().anyMatch(task ->
                task.kind() == dev.voidcraft.model.atmosphere.DamageControlTaskKind.REPAIR_BULKHEAD));
        assertTrue(currentDoor(door.key()).open());
    }

    @Test
    @DisplayName("manual actions retain ordering and the final override defeats automatic closure")
    void manualOrderingAndOverride() {
        publishBulkhead(true, true);
        ComponentRecord door = registerDoor(new DoorExtension(false, DoorControlMode.AUTOMATIC));
        registerPower(PowerTypes.GENERATOR, cell(6), 256);
        system.requestDoor(handle, door.key(), DoorControlCommand.CLOSE, stamp());
        system.requestDoor(handle, door.key(), DoorControlCommand.OPEN, stamp());

        DecompressionShipView view = step();

        assertEquals(2, view.bulkheads().size());
        assertEquals(BulkheadOutcome.MANUAL_CLOSED, view.bulkheads().get(0).outcome());
        assertEquals(BulkheadOutcome.MANUAL_OPEN, view.bulkheads().get(1).outcome());
        assertTrue(currentDoor(door.key()).open());
        assertEquals(DoorControlMode.MANUAL_OPEN, currentDoor(door.key()).controlMode());
        assertTrue(step().bulkheads().isEmpty(),
                "an open manual override is not silently reclaimed by automation");
    }

    @Test
    @DisplayName("a later command returning to the original state cancels the staged mutation")
    void finalCommandReturningToOriginalCancelsCommit() {
        publishBulkhead(false, true);
        ComponentRecord door = registerDoor(DoorExtension.CLOSED);
        registerPower(PowerTypes.GENERATOR, cell(6), 256);
        system.requestDoor(handle, door.key(), DoorControlCommand.OPEN, stamp());
        system.requestDoor(handle, door.key(), DoorControlCommand.CLOSE, stamp());

        DecompressionShipView view = step();

        assertEquals(2, view.bulkheads().size());
        assertEquals(BulkheadOutcome.MANUAL_OPEN, view.bulkheads().get(0).outcome());
        assertEquals(BulkheadOutcome.MANUAL_CLOSED, view.bulkheads().get(1).outcome());
        assertFalse(currentDoor(door.key()).open());
        assertEquals(DoorControlMode.MANUAL_CLOSED, currentDoor(door.key()).controlMode());
    }

    @Test
    @DisplayName("same-tick damage invalidates a staged closure and corrects the published outcome")
    void damageBetweenSolveAndCommitWinsTheRace() {
        publishBulkhead(true);
        ComponentRecord door = registerDoor(new DoorExtension(true, DoorControlMode.AUTOMATIC));
        registerPower(PowerTypes.GENERATOR, cell(6), 256);
        step();

        TickStamp solveTick = stamp();
        powerTopology.pumpTopology();
        gas.declareDemand(handle, solveTick);
        system.declareBulkheadDemand(handle, solveTick);
        allocation.solve(handle, solveTick);
        gas.solve(handle, solveTick);
        DecompressionShipView provisional = system.solve(handle, solveTick).orElseThrow();
        assertEquals(BulkheadOutcome.AUTOMATIC_CLOSED,
                provisional.bulkheads().get(0).outcome());

        destroy(door);
        assertEquals(0, system.commit(handle, solveTick));

        DecompressionShipView committed = system.last(SHIP).orElseThrow();
        assertEquals(BulkheadOutcome.DAMAGED, committed.bulkheads().get(0).outcome());
        assertTrue(committed.bulkheads().get(0).open());
        assertTrue(currentDoor(door.key()).open());
        assertTrue(committed.tasks().stream().anyMatch(task ->
                task.kind()
                        == dev.voidcraft.model.atmosphere.DamageControlTaskKind.REPAIR_BULKHEAD));
    }

    @Test
    @DisplayName("a pressure door cannot be configured as an automatic bulkhead")
    void automaticRequiresPhysicalBulkhead() {
        publishPressureDoor(false);
        ComponentRecord door = registerDoor(DoorExtension.CLOSED);
        DoorRequestResult result =
                system.requestDoor(handle, door.key(), DoorControlCommand.AUTOMATIC, stamp());
        assertEquals(
                DoorRequestFault.AUTOMATIC_REQUIRES_BULKHEAD,
                result.fault().orElseThrow());
    }

    @Test
    @DisplayName("dirty topology degrades without effects, closures, or stale queued commands")
    void dirtyTopologyFailsClosed() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 64, cell(0), cell(3))
                .dirty()
                .build());
        ComponentRecord door = registerDoor(DoorExtension.CLOSED);
        system.requestDoor(handle, door.key(), DoorControlCommand.OPEN, stamp());

        DecompressionShipView view = step();

        assertEquals(DecompressionDegradeReason.TOPOLOGY_DIRTY, view.degrade());
        assertTrue(view.entityEffects().isEmpty());
        assertTrue(view.bulkheads().isEmpty());
        assertFalse(currentDoor(door.key()).open());
    }

    @Test
    @DisplayName("a lifecycle fence invalidates pending manual work and the old incarnation")
    void lifecycleFenceInvalidatesRequests() {
        publishPressureDoor(false);
        ComponentRecord door = registerDoor(DoorExtension.CLOSED);
        system.requestDoor(handle, door.key(), DoorControlCommand.OPEN, stamp());
        ShipHandle missing = new ShipHandle(SHIP, handle.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                handle,
                missing,
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.MISSING,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                stamp()));

        assertEquals(
                DoorRequestFault.EPOCH_SUPERSEDED,
                system.requestDoor(handle, door.key(), DoorControlCommand.OPEN, stamp())
                        .fault().orElseThrow());
        assertEquals(
                DoorRequestFault.SHIP_NOT_ACTIVE,
                system.requestDoor(missing, door.key(), DoorControlCommand.OPEN, stamp())
                        .fault().orElseThrow());
        assertTrue(system.last(SHIP).isEmpty(),
                "a fenced incarnation cannot keep projecting its old breach state");
        assertFalse(currentDoor(door.key()).open());
    }

    @Test
    @DisplayName("an unchanged authoritative outcome keeps one stable replication version")
    void unchangedViewKeepsVersion() {
        publishPressureDoor(false);
        long first = step().stateVersion();
        long second = step().stateVersion();
        assertEquals(first, second);
    }

    @Test
    @DisplayName("a regressed topology version cannot reapply an old breach")
    void regressedTopologyVersionIsRefused() {
        publishBreach();
        assertEquals(DecompressionDegradeReason.NONE, step().degrade());
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 0L)
                .breachedRoom(A, 64, cell(0), cell(3))
                .breachAt(cell(5), A)
                .build());

        DecompressionShipView stale = step();

        assertEquals(DecompressionDegradeReason.STALE_TOPOLOGY_VERSION, stale.degrade());
        assertTrue(stale.sources().isEmpty());
        assertTrue(stale.entityEffects().isEmpty());
    }

    @Test
    @DisplayName("a newer topology waits for the matching authoritative pressure solve")
    void staleAtmosphereVersionIsRefused() {
        publishBreach();
        assertEquals(DecompressionDegradeReason.NONE, step().degrade());
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .breachedRoom(A, 64, cell(0), cell(3))
                .breachAt(cell(6), A)
                .build());

        DecompressionShipView stale = system.solve(handle, stamp()).orElseThrow();

        assertEquals(DecompressionDegradeReason.STALE_ATMOSPHERE_VERSION, stale.degrade());
        assertTrue(stale.sources().isEmpty());
        assertEquals(DecompressionDegradeReason.NONE, step().degrade(),
                "the matching gas solve recovers on the next tick");
    }

    private DecompressionShipView step() {
        TickStamp stamp = stamp();
        powerTopology.pumpTopology();
        gas.declareDemand(handle, stamp);
        system.declareBulkheadDemand(handle, stamp);
        allocation.solve(handle, stamp);
        gas.solve(handle, stamp);
        DecompressionShipView view = system.solve(handle, stamp).orElseThrow();
        system.commit(handle, stamp);
        return view;
    }

    @Test
    void hatchBankCanOnlyMoveThroughItsDriveAndRetainsThePressureInterlock() {
        publishBulkhead(false, false);
        var door = registry.register(SHIP, AtmosphereTypes.BAY_LEAF, new ComponentPlacement(cell(5), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(DoorExtension.LEAF_CLOSED), ComponentCause.EXPLICIT_MUTATION, stamp()).orElseThrow();
        registerPower(PowerTypes.GENERATOR, cell(8), 64);
        var drive = registerPower(PowerTypes.CONSUMER, cell(9), 12);
        step();
        assertFalse(system.requestDoor(handle, door.key(), DoorControlCommand.OPEN, stamp()).isAccepted());
        assertFalse(system.overrideDoor(handle, door.key(), stamp()).isAccepted());
        system.requestBayLeaf(handle, door.key(), DoorControlCommand.OPEN, drive.key(), stamp());
        step();
        assertFalse(currentDoor(door.key()).open(), "the powered common drive still observes the pressure limit");
        publishBulkhead(false, true);
        system.requestBayLeaf(handle, door.key(), DoorControlCommand.OPEN, drive.key(), stamp());
        step();
        assertTrue(currentDoor(door.key()).open(), "a powered bay moves even a leaf remote from its feed");
    }

    @Test
    void sharedCabinHatchCannotOpenIfTheRoofStartsMovingBetweenCommandAndSolve() {
        publishBulkhead(false, true);
        var door = registerDoor(DoorExtension.CLOSED);
        registerPower(PowerTypes.GENERATOR, cell(4), 64);
        step();
        assertTrue(system.requestDoor(handle, door.key(), DoorControlCommand.OPEN, stamp()).isAccepted());
        system.setMechanicalInterlock((ship, cell) -> !cell.equals(door.placement().cell()));
        step();
        assertFalse(currentDoor(door.key()).open());
        assertFalse(system.overrideDoor(handle, door.key(), stamp()).isAccepted());
        system.setMechanicalInterlock((ship, cell) -> true);
        assertTrue(system.requestDoor(handle, door.key(), DoorControlCommand.OPEN, stamp()).isAccepted());
        step();
        assertTrue(currentDoor(door.key()).open());
    }

    private void publishBreach() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .breachedRoom(A, 64, cell(0), cell(3))
                .breachAt(cell(5), A)
                .build());
        installNominalRoom();
    }

    private void installNominalRoom() {
        gas.install(SHIP, List.of(new CompartmentGasRecord(
                cell(0),
                64,
                dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults()
                        .nominalAtmosphere(64))));
    }

    private void publishBulkhead(boolean open) {
        publishBulkhead(open, false);
    }

    /**
     * Two rooms joined by one bulkhead door.
     *
     * <p>{@code equalised} decides whether the far room holds air. Issue #129's pressure interlock
     * refuses to open a door across a differential above its rating, and a room at sea level beside
     * a room at vacuum is the largest differential this model has — so a test that is about staging,
     * ordering or automation and not about pressure has to say which of the two worlds it is in
     * rather than opening the hull by accident.
     *
     * @param open whether the aperture starts conducting
     * @param equalised whether the far room holds the same nominal atmosphere as the near one
     */
    private void publishBulkhead(boolean open, boolean equalised) {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 64, cell(0), cell(3))
                .room(B, 64, cell(10), cell(8))
                .bulkhead(cell(5), open, A, B)
                .build());
        CompartmentAtmosphere nominal = dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults()
                .nominalAtmosphere(64);
        gas.install(SHIP, List.of(
                new CompartmentGasRecord(cell(0), 64, nominal),
                new CompartmentGasRecord(
                        cell(10), 64, equalised ? nominal : CompartmentAtmosphere.VACUUM)));
    }

    private void publishPressureDoor(boolean open) {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 64, cell(0), cell(3))
                .room(B, 64, cell(10), cell(8))
                .link(dev.voidcraft.model.atmosphere.ConnectionKind.DOOR, open, 1, A, B)
                .build());
    }

    private ComponentRecord registerDoor(DoorExtension extension) {
        return registry.register(
                SHIP,
                AtmosphereTypes.DOOR,
                new ComponentPlacement(cell(5), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerPower(ComponentTypeId type, BlockCell cell, int declared) {
        return registry.register(
                SHIP,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 64, true)),
                ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
    }

    private ComponentResult<ComponentRecord> mutateDoor(
            ShipHandle ship,
            ComponentKey key,
            ComponentRevision expectedRevision,
            DoorExtension next,
            TickStamp stamp) {
        ComponentRecord record = registry.get(key, ship.ship()).orElseThrow();
        return registry.update(
                key,
                ship.ship(),
                expectedRevision,
                record.health(),
                record.operatingState(),
                Optional.of(next),
                ComponentCause.EXPLICIT_MUTATION,
                stamp);
    }

    private DoorExtension currentDoor(ComponentKey key) {
        return (DoorExtension) registry.get(key, SHIP).orElseThrow().extension().orElseThrow();
    }

    private void destroy(ComponentRecord door) {
        ComponentRecord record = registry.get(door.key(), SHIP).orElseThrow();
        registry.update(
                record.key(),
                SHIP,
                record.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                record.extension(),
                ComponentCause.EXPLICIT_MUTATION,
                stamp());
    }

    private void admit() {
        ShipHandle untracked = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(SHIP, untracked.epoch().next());
        ShipHandle active = new ShipHandle(SHIP, discovered.epoch().next());
        for (ShipLifecycleTransition transition : List.of(
                new ShipLifecycleTransition(
                        untracked,
                        discovered,
                        ShipLifecycleState.UNTRACKED,
                        ShipLifecycleState.DISCOVERED,
                        LifecycleReason.APPEARED_IN_LOADED_SET,
                        stamp()),
                new ShipLifecycleTransition(
                        discovered,
                        active,
                        ShipLifecycleState.DISCOVERED,
                        ShipLifecycleState.ACTIVE,
                        LifecycleReason.INDEX_BUILD_PUBLISHED,
                        stamp()))) {
            powerTopology.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
            gas.onLifecycleTransition(transition);
            system.onLifecycleTransition(transition);
        }
        handle = active;
    }

    private TickStamp stamp() {
        return new TickStamp(++tick);
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }

    private static DecompressionEntitySnapshot entity(
            long id, ModelPoint position, double mass, boolean obstructed) {
        return new DecompressionEntitySnapshot(
                new DecompressionEntityKey(id, id),
                DecompressionEntityCategory.PLAYER,
                position,
                mass,
                obstructed);
    }

    private static final class FixedStatePort implements ShipStatePort {
        private ShipFrame frame;

        private FixedStatePort(ShipFrame frame) {
            this.frame = frame;
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return ShipResult.of(frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("decompression only reads the P1 frame");
        }
    }

    private static final class FakeEntities implements DecompressionEntityPort {
        private final List<DecompressionEntitySnapshot> snapshots = new ArrayList<>();
        private final List<WorldVector> appliedWorld = new ArrayList<>();
        private final List<WorldPoint> queriedWorldSources = new ArrayList<>();
        private boolean bulkheadObstructed;

        @Override
        public DecompressionCandidateBatch candidates(
                ShipHandle ship,
                ShipFrame frame,
                ModelPoint source,
                double radiusMetres,
                int limit) {
            queriedWorldSources.add(frame.toWorld(source));
            int included = Math.min(snapshots.size(), limit);
            return new DecompressionCandidateBatch(
                    snapshots.subList(0, included), snapshots.size() > included);
        }

        @Override
        public boolean bulkheadObstructed(
                ShipHandle ship, ShipFrame frame, BlockCell cell) {
            return bulkheadObstructed;
        }

        @Override
        public boolean applyVelocityChange(
                ShipHandle ship,
                ShipFrame frame,
                DecompressionEntityKey entity,
                ModelVector velocityChangeModel) {
            appliedWorld.add(frame.toWorld(velocityChangeModel));
            return true;
        }
    }
}
