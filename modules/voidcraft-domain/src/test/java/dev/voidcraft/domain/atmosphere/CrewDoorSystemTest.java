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
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentResult;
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
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Doors for people (Issue #279, ADR-0049 D8): an automatic door opens for a crew member who walks up to it
 * and closes behind them, a hand on a door works it, the pressure interlock still holds and says why, and
 * nothing walks every door of a ship to find the ones somebody is at.
 */
class CrewDoorSystemTest {

    private static final ShipKey SHIP = new ShipKey(279L);
    private static final CompartmentId A = new CompartmentId(1L);
    private static final CompartmentId B = new CompartmentId(2L);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final UUID CREW = UUID.fromString("00000000-0000-0000-0000-000000000279");
    private static final BlockCell DOOR = new BlockCell(5, 0, 0);
    /** The upper cell of a two-high doorway. */
    private static final BlockCell DOOR_UP = new BlockCell(5, 1, 0);
    /** Standing in room A, a metre and a half from the doorway. */
    private static final ModelPoint AT_DOOR = new ModelPoint(4.0, 0.0, 0.5);
    private static final ModelPoint FAR = new ModelPoint(0.5, 0.0, 0.5);

    private ComponentRegistry registry;
    private PowerNetworkSystem powerTopology;
    private PowerAllocationSystem allocation;
    private AtmosphereTopologyStub topology;
    private CompartmentAtmosphereSystem gas;
    private DecompressionSystem decompression;
    private CrewDoorSystem crewDoors;
    private ShipHandle handle;
    private long tick;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        AtmosphereTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        powerTopology = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, powerTopology, Optional.empty());
        registry.addListener(powerTopology);
        registry.addListener(allocation);
        topology = new AtmosphereTopologyStub();
        gas = new CompartmentAtmosphereSystem(topology, registry, allocation,
                dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults(), Optional.empty());
        ShipFrame frame = new ShipFrame(new DimensionKey("minecraft", "overworld"), ModelPoint.ORIGIN,
                WorldPoint.ORIGIN, Rotation.ofAxisAngle(0, 1, 0, 0.0), 1.0);
        ShipStatePort state = new ShipStatePort() {
            @Override
            public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
                return ShipResult.of(frame);
            }

            @Override
            public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
                throw new UnsupportedOperationException();
            }
        };
        decompression = new DecompressionSystem(registry, topology, this::mutateDoor, gas, allocation, state,
                new NobodyInTheWay(), DecompressionTuning.defaults());
        crewDoors = new CrewDoorSystem(registry, decompression);
        registry.addListener(crewDoors);
        admit();
    }

    @Test
    @DisplayName("an automatic door opens for a crew member who walks up, and closes behind them")
    void approachOpensAndLeavingCloses() {
        rooms(true, true);
        ComponentRecord door = door(new DoorExtension(false, DoorControlMode.AUTOMATIC));
        power();
        step(List.of(new CrewDoorSystem.Crew(CREW, FAR)));
        assertFalse(current(door).open(), "nobody near it: it rests shut");

        DecompressionShipView opened = step(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
        assertTrue(current(door).open(), "opened for the crew member at it");
        assertEquals(DoorControlMode.AUTOMATIC, current(door).controlMode(), "and still automatic");
        assertEquals(BulkheadOutcome.PRESENCE_OPENED, opened.bulkheads().get(0).outcome());

        for (int i = 0; i < CrewDoorSystem.CLOSE_DELAY_TICKS - 1; i++) {
            step(List.of());
            assertTrue(current(door).open(), "it waits for them to be through: tick " + i);
        }
        for (int i = 0; i < CrewDoorSystem.RETRY_TICKS + 2 && current(door).open(); i++) {
            step(List.of());
        }
        assertFalse(current(door).open(), "closed behind them");
        assertEquals(DoorControlMode.AUTOMATIC, current(door).controlMode());
        assertEquals(0, crewDoors.openAutomaticCount(SHIP));
    }

    @Test
    @DisplayName("the pressure interlock holds a door against vacuum, says why once, and opens when it is safe")
    void theInterlockRefusesWithItsReason() {
        rooms(true, false);
        ComponentRecord door = door(new DoorExtension(false, DoorControlMode.AUTOMATIC));
        power();
        step(List.of());
        List<CrewDoorSystem.Notice> first = observe(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
        settle();
        assertFalse(current(door).open(), "vacuum beyond: it stays shut");
        assertEquals(1, first.size(), first.toString());
        assertEquals(CrewDoorSystem.NoticeKind.SEALED_VACUUM, first.get(0).kind());
        assertEquals(0.0, first.get(0).kilopascals(), 0.5, "the vacuum side's pressure");
        for (int i = 0; i < CrewDoorSystem.RETRY_TICKS * 3; i++) {
            List<CrewDoorSystem.Notice> again = observe(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
            settle();
            assertTrue(again.isEmpty(), "told once, not every tick: " + again);
        }

        rooms(true, true);
        for (int i = 0; i < CrewDoorSystem.RETRY_TICKS + 2 && !current(door).open(); i++) {
            step(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
        }
        assertTrue(current(door).open(), "the far room holds air now, so it opens as soon as it is asked again");
    }

    @Test
    @DisplayName("a door held shut or held open is not moved by walking past it")
    void heldDoorsAreLeftAlone() {
        rooms(true, true);
        ComponentRecord shut = door(DoorExtension.CLOSED);
        power();
        for (int i = 0; i < 30; i++) {
            step(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
        }
        assertFalse(current(shut).open());
        assertEquals(DoorControlMode.MANUAL_CLOSED, current(shut).controlMode());
    }

    @Test
    @DisplayName("a hand on a door toggles it into manual, sneak puts a blast door on automatic, reach is checked")
    void aHandWorksTheDoor() {
        rooms(true, true);
        ComponentRecord door = door(DoorExtension.CLOSED);
        power();
        step(List.of());
        assertEquals(CrewDoorSystem.NoticeKind.OUT_OF_REACH,
                crewDoors.use(handle, CREW, new ModelPoint(-3.0, 0.0, 0.5), DOOR, false, stamp()).kind());
        settle();
        assertFalse(current(door).open(), "a request from beyond reach moves nothing");

        assertEquals(CrewDoorSystem.NoticeKind.HELD_OPEN,
                crewDoors.use(handle, CREW, AT_DOOR, DOOR, false, stamp()).kind());
        settle();
        assertEquals(new DoorExtension(true, DoorControlMode.MANUAL_OPEN), current(door));

        assertEquals(CrewDoorSystem.NoticeKind.LOCKED,
                crewDoors.use(handle, CREW, AT_DOOR, DOOR, false, stamp()).kind());
        settle();
        assertEquals(DoorExtension.CLOSED, current(door));

        assertEquals(CrewDoorSystem.NoticeKind.AUTOMATIC,
                crewDoors.use(handle, CREW, AT_DOOR, DOOR, true, stamp()).kind());
        settle();
        assertEquals(DoorControlMode.AUTOMATIC, current(door).controlMode());
    }

    @Test
    @DisplayName("a hand on a door with vacuum beyond is refused by the interlock, with its reason")
    void aHandIsRefusedByTheInterlock() {
        rooms(true, false);
        ComponentRecord door = door(DoorExtension.CLOSED);
        power();
        step(List.of());
        CrewDoorSystem.Notice notice = crewDoors.use(handle, CREW, AT_DOOR, DOOR, false, stamp());
        settle();
        assertEquals(CrewDoorSystem.NoticeKind.SEALED_VACUUM, notice.kind());
        assertFalse(current(door).open());
    }

    @Test
    @DisplayName("a two-high doorway opens as one for a crew member, and closes as one behind them")
    void aDoorwayMovesAsOne() {
        tallDoorway();
        ComponentRecord lower = door(DOOR, new DoorExtension(false, DoorControlMode.AUTOMATIC));
        ComponentRecord upper = door(DOOR_UP, new DoorExtension(false, DoorControlMode.AUTOMATIC));
        power();
        power(new BlockCell(6, 1, 0));
        step(List.of());
        step(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
        assertTrue(current(lower).open() && current(upper).open(), "both cells of the doorway open");
        for (int i = 0; i < CrewDoorSystem.CLOSE_DELAY_TICKS + CrewDoorSystem.RETRY_TICKS + 2
                && (current(lower).open() || current(upper).open()); i++) {
            step(List.of());
        }
        assertFalse(current(lower).open() || current(upper).open(), "and both close behind them");
    }

    @Test
    @DisplayName("an open automatic door nobody comes near stays as Damage Control set it; one walked through closes")
    void anUntendedDoorKeepsItsPosition() {
        rooms(true, true);
        ComponentRecord door = door(new DoorExtension(true, DoorControlMode.AUTOMATIC));
        power();
        for (int i = 0; i < 100; i++) {
            step(List.of());
        }
        assertTrue(current(door).open(), "open and automatic, to seal on a breach: nobody has walked through it");
        assertEquals(0, crewDoors.lastExamined(), "and nothing looked at it");

        step(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
        for (int i = 0; i < CrewDoorSystem.CLOSE_DELAY_TICKS + CrewDoorSystem.RETRY_TICKS + 2 && current(door).open();
                i++) {
            step(List.of());
        }
        assertFalse(current(door).open(), "a crew member walked through it, and it closed behind them");
        assertEquals(DoorControlMode.AUTOMATIC, current(door).controlMode());
    }

    @Test
    @DisplayName("authority: a hand cannot open the hull, reach a door from afar, or reach a ship's old incarnation")
    void aHandHasOnlyACrewMembersAuthority() {
        hull(false);
        ComponentRecord door = door(DoorExtension.CLOSED);
        power();
        step(List.of());
        // Vacuum both sides, so the interlock has nothing to refuse; the hull is still not a hand's to open.
        assertEquals(CrewDoorSystem.NoticeKind.OPENS_HULL,
                crewDoors.use(handle, CREW, AT_DOOR, DOOR, false, stamp()).kind());
        settle();
        assertFalse(current(door).open(), "the hull stays shut");

        rooms(true, true);
        step(List.of());
        ShipHandle stale = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        assertEquals(CrewDoorSystem.NoticeKind.UNAVAILABLE,
                crewDoors.use(stale, CREW, AT_DOOR, DOOR, false, stamp()).kind());
        settle();
        assertFalse(current(door).open(), "a hand on a ship that has since been rediscovered moves nothing");
        assertEquals(CrewDoorSystem.NoticeKind.OUT_OF_REACH,
                crewDoors.use(handle, CREW, new ModelPoint(5.5, 6.0, 0.5), DOOR, false, stamp()).kind());
        settle();
        assertFalse(current(door).open(), "nor does one from the deck above");
    }

    @Test
    @DisplayName("a crew member waiting while the topology publishes is queued once, not once a retry")
    void aWaitIsQueuedOnce() {
        rooms(true, true);
        ComponentRecord door = door(new DoorExtension(false, DoorControlMode.AUTOMATIC));
        power();
        step(List.of());
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L + tick)
                .room(A, 64, new BlockCell(0, 0, 0), new BlockCell(3, 0, 0))
                .room(B, 64, new BlockCell(10, 0, 0), new BlockCell(8, 0, 0))
                .bulkhead(DOOR, false, A, B)
                .dirty()
                .build());
        // Forty retries: more than the 32 actions a ship's queue holds.
        for (int i = 0; i < CrewDoorSystem.RETRY_TICKS * 40; i++) {
            step(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
            assertFalse(current(door).open(), "nothing moves while the topology publishes");
        }
        assertTrue(decompression.requestDoor(handle, door.key(),
                dev.voidcraft.model.atmosphere.DoorControlCommand.CLOSE, stamp()).isAccepted(),
                "Damage Control's key still has room in the queue it shares");
        rooms(true, true);
        step(List.of(new CrewDoorSystem.Crew(CREW, AT_DOOR)));
        settle();
        assertFalse(current(door).open() && current(door).controlMode() == DoorControlMode.AUTOMATIC,
                "Damage Control's later CLOSE is decided after the walk-up, and holds it shut");
        assertEquals(DoorControlMode.MANUAL_CLOSED, current(door).controlMode());
    }

    @Test
    @DisplayName("ten thousand doors, one crew member: only the doors near them are looked at")
    void noPerTickScan() {
        rooms(true, true);
        for (int i = 0; i < 10_000; i++) {
            registry.register(SHIP, AtmosphereTypes.DOOR,
                    new ComponentPlacement(new BlockCell(100 + (i % 100) * 3, 0, 100 + (i / 100) * 3), UP),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new DoorExtension(false, DoorControlMode.AUTOMATIC)), ComponentCause.EXPLICIT_MUTATION,
                    stamp());
        }
        crewDoors.observe(handle, List.of(), stamp());
        assertEquals(0, crewDoors.lastExamined(), "nobody aboard and every automatic door shut: nothing");
        crewDoors.observe(handle, List.of(new CrewDoorSystem.Crew(CREW, new ModelPoint(250.0, 0.0, 250.0))),
                stamp());
        assertTrue(crewDoors.lastExamined() > 0 && crewDoors.lastExamined() <= 25,
                "the doors round one crew member: " + crewDoors.lastExamined());
    }

    // ------------------------------------------------------------------ fixture

    private List<CrewDoorSystem.Notice> observe(List<CrewDoorSystem.Crew> crew) {
        return crewDoors.observe(handle, crew, new TickStamp(tick + 1));
    }

    private DecompressionShipView step(List<CrewDoorSystem.Crew> crew) {
        TickStamp stamp = stamp();
        crewDoors.observe(handle, crew, stamp);
        return solve(stamp);
    }

    private DecompressionShipView settle() {
        return solve(stamp());
    }

    private DecompressionShipView solve(TickStamp stamp) {
        powerTopology.pumpTopology();
        gas.declareDemand(handle, stamp);
        decompression.declareBulkheadDemand(handle, stamp);
        allocation.solve(handle, stamp);
        gas.solve(handle, stamp);
        DecompressionShipView view = decompression.solve(handle, stamp).orElseThrow();
        decompression.commit(handle, stamp);
        return view;
    }

    /** Room A and room B either side of one bulkhead at {@link #DOOR}, each with air or not. */
    private void rooms(boolean aHoldsAir, boolean bHoldsAir) {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L + tick)
                .room(A, 64, new BlockCell(0, 0, 0), new BlockCell(3, 0, 0))
                .room(B, 64, new BlockCell(10, 0, 0), new BlockCell(8, 0, 0))
                .bulkhead(DOOR, false, A, B)
                .build());
        CompartmentAtmosphere nominal = dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults()
                .nominalAtmosphere(64);
        CompartmentAtmosphere vacuum = CompartmentAtmosphere.VACUUM;
        gas.install(SHIP, List.of(
                new CompartmentGasRecord(new BlockCell(0, 0, 0), 64, aHoldsAir ? nominal : vacuum),
                new CompartmentGasRecord(new BlockCell(10, 0, 0), 64, bHoldsAir ? nominal : vacuum)));
    }

    /** Room A and room B either side of a two-high bulkhead doorway at {@link #DOOR} and {@link #DOOR_UP}. */
    private void tallDoorway() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L + tick)
                .room(A, 64, new BlockCell(0, 0, 0), new BlockCell(3, 0, 0))
                .room(B, 64, new BlockCell(10, 0, 0), new BlockCell(8, 0, 0))
                .bulkheadAt(List.of(DOOR, DOOR_UP), false, A, B)
                .build());
        CompartmentAtmosphere nominal = dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults()
                .nominalAtmosphere(64);
        gas.install(SHIP, List.of(
                new CompartmentGasRecord(new BlockCell(0, 0, 0), 64, nominal),
                new CompartmentGasRecord(new BlockCell(10, 0, 0), 64, nominal)));
    }

    /** Room A, with or without air, and a door at {@link #DOOR} from it straight out through the hull. */
    private void hull(boolean aHoldsAir) {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L + tick)
                .room(A, 64, new BlockCell(0, 0, 0), new BlockCell(3, 0, 0))
                .doorAt(false, true, List.of(DOOR), A)
                .build());
        gas.install(SHIP, List.of(new CompartmentGasRecord(new BlockCell(0, 0, 0), 64, aHoldsAir
                ? dev.voidcraft.model.atmosphere.AtmosphereTuning.defaults().nominalAtmosphere(64)
                : CompartmentAtmosphere.VACUUM)));
    }

    private ComponentRecord door(DoorExtension extension) {
        return door(DOOR, extension);
    }

    private ComponentRecord door(BlockCell cell, DoorExtension extension) {
        return registry.register(SHIP, AtmosphereTypes.DOOR, new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL, Optional.of(extension),
                ComponentCause.EXPLICIT_MUTATION, stamp()).orElseThrow();
    }

    private void power() {
        power(new BlockCell(6, 0, 0));
    }

    /** A generator at a cell: a door's motor draws from the network beside it. */
    private void power(BlockCell cell) {
        registry.register(SHIP, PowerTypes.GENERATOR, new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 256, 64, true)),
                ComponentCause.EXPLICIT_MUTATION, stamp()).orElseThrow();
    }

    private DoorExtension current(ComponentRecord door) {
        return (DoorExtension) registry.get(door.key(), SHIP).orElseThrow().extension().orElseThrow();
    }

    private ComponentResult<ComponentRecord> mutateDoor(ShipHandle ship, ComponentKey key,
            ComponentRevision expectedRevision, DoorExtension next, TickStamp stamp) {
        ComponentRecord record = registry.get(key, ship.ship()).orElseThrow();
        return registry.update(key, ship.ship(), expectedRevision, record.health(), record.operatingState(),
                Optional.of(next), ComponentCause.EXPLICIT_MUTATION, stamp);
    }

    private void admit() {
        ShipHandle untracked = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(SHIP, untracked.epoch().next());
        ShipHandle active = new ShipHandle(SHIP, discovered.epoch().next());
        for (ShipLifecycleTransition transition : List.of(
                new ShipLifecycleTransition(untracked, discovered, ShipLifecycleState.UNTRACKED,
                        ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, stamp()),
                new ShipLifecycleTransition(discovered, active, ShipLifecycleState.DISCOVERED,
                        ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()))) {
            powerTopology.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
            gas.onLifecycleTransition(transition);
            decompression.onLifecycleTransition(transition);
            crewDoors.onLifecycleTransition(transition);
        }
        handle = active;
    }

    private TickStamp stamp() {
        return new TickStamp(++tick);
    }

    /** No entity is ever in a closing leaf. */
    private static final class NobodyInTheWay implements DecompressionEntityPort {
        @Override
        public DecompressionCandidateBatch candidates(ShipHandle ship, ShipFrame frame, ModelPoint source,
                double radiusMetres, int limit) {
            return new DecompressionCandidateBatch(new ArrayList<>(), false);
        }

        @Override
        public boolean bulkheadObstructed(ShipHandle ship, ShipFrame frame, BlockCell cell) {
            return false;
        }

        @Override
        public boolean applyVelocityChange(ShipHandle ship, ShipFrame frame, DecompressionEntityKey entity,
                ModelVector velocityChangeModel) {
            return false;
        }
    }
}
