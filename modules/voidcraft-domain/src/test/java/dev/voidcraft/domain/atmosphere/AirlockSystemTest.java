package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStall;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import dev.voidcraft.model.atmosphere.CompartmentGasRecord;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.InterlockVerdict;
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
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The airlock cycle against the merged gas, power and door systems.
 *
 * <p>Nothing here is stubbed except the published topology, which the stub exists to let a test
 * <em>state</em> rather than arrange for. The gas is the real {@link CompartmentAtmosphereSystem},
 * the watts are the real ADR-0016 allocator over a real conduit trunk, and the doors are the real
 * {@link DecompressionSystem} — so "the cycle drew power", "the cycle moved gas" and "the door
 * opened" are the production statements and not the harness's.
 *
 * <p>{@link #republish()} stands in for P4: the real topology system republishes a view when a
 * door commits, and without that the aperture's {@code open} flag would never move under the
 * cycle. It bumps the version only when a door actually changed, exactly as the real one does.
 */
class AirlockSystemTest {

    private static final ShipKey SHIP = new ShipKey(129L);
    private static final CompartmentId LOCK = new CompartmentId(1L);
    private static final CompartmentId INTERIOR = new CompartmentId(2L);
    private static final BlockCell LOCK_AIR = new BlockCell(0, 0, 0);
    private static final BlockCell INTERIOR_AIR = new BlockCell(10, 0, 0);
    private static final BlockCell CONTROLLER_CELL = new BlockCell(0, -1, 0);
    private static final BlockCell INNER_DOOR_CELL = new BlockCell(1, 0, 0);
    private static final BlockCell OUTER_DOOR_CELL = new BlockCell(-1, 0, 0);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final int LOCK_CELLS = 2;
    private static final int INTERIOR_CELLS = 64;

    /** Fast enough to read: one tick moves a whole lock, and the hold is four ticks. */
    private static final AirlockTuning FAST =
            new AirlockTuning(500.0, 100.0, 50_000.0, 48, 4, 16, 16);

    private ComponentRegistry registry;
    private PowerNetworkSystem powerTopology;
    private PowerAllocationSystem allocation;
    private AtmosphereTopologyStub topology;
    private CompartmentAtmosphereSystem gas;
    private DecompressionSystem decompression;
    private AirlockSystem airlocks;
    private ObstructionPort entities;
    private ShipHandle handle;
    private long tick;
    private long topologyVersion = 1L;
    private boolean publishedInnerOpen;
    private boolean publishedOuterOpen;
    private ComponentKey controller;
    private ComponentKey innerDoor;
    private ComponentKey outerDoor;
    /** What the outside of the exterior door reads; zero is space, which every older test assumes. */
    private double ambientPascals;
    private double vacuumLoss;
    private double lifeSupportAdded;
    private double lifeSupportRemoved;

    @BeforeEach
    void setUp() {
        build(FAST, true);
    }

    // ---------------------------------------------------------------- the cycle

    @Test
    @DisplayName("a player in vacuum gets in: the lock pumps down, unlocks, and reseals")
    void aFullOutwardCycleRunsAndReseals() {
        cycle(AirlockSide.EXTERIOR);

        assertEquals(AirlockPhase.EQUALISING, run(1).phase());
        assertTrue(pressureOf(LOCK) <= FAST.evacuatedPressurePascals(),
                "one tick of this pump empties a two-cell lock, to " + pressureOf(LOCK) + " Pa");

        assertTrue(runUntil(AirlockPhase.UNLOCKED, 8), "the lock unlocks once it is evacuated");
        assertTrue(outerOpen(), "the door the cycle was working toward is the one that opened");
        assertFalse(innerOpen(), "the inner door never opened onto vacuum");

        assertTrue(runUntil(AirlockPhase.IDLE, 20), "the hold expires and the lock reseals");
        assertFalse(outerOpen());
        assertFalse(innerOpen());
        assertEquals(AirlockStall.NONE, status().stall());
    }

    @Test
    @DisplayName("landed in open air a lock at a safe pressure opens outward without pumping down")
    void aLockInOpenAirOpensWithoutPumpingDown() {
        ambientPascals = AtmosphereTuning.SEA_LEVEL_PASCALS;
        build(FAST, true);
        step();
        double before = pressureOf(LOCK);

        cycle(AirlockSide.EXTERIOR);
        double pumped = 0.0;
        for (int i = 0; i < 6 && !outerOpen(); i++) {
            pumped += run(1).pumpedMoles();
        }

        assertTrue(outerOpen(), "the outer door opened");
        assertEquals(0.0, pumped, 0.0, "no pressurisation cycle ran");
        assertEquals(before, pressureOf(LOCK), 1.0, "the lock was never pumped down");
    }

    @Test
    @DisplayName("landed in open air an evacuated lock is still brought to a safe pressure first")
    void anEvacuatedLockInOpenAirStillEqualises() {
        ambientPascals = AtmosphereTuning.SEA_LEVEL_PASCALS;
        build(FAST, true);
        evacuateTheLock();

        cycle(AirlockSide.EXTERIOR);
        double pumped = 0.0;
        for (int i = 0; i < 30 && !outerOpen(); i++) {
            pumped += run(1).pumpedMoles();
        }

        assertTrue(pumped > 0.0, "gas was pumped into the evacuated lock");
        assertTrue(outerOpen(), "and then the door opened across a safe differential");
        assertTrue(pressureOf(LOCK) > 90_000.0, "the lock is not left in vacuum: " + pressureOf(LOCK));
    }
    // ---------------------------------------------------------------- after the door opens

    @Test
    @DisplayName("open air: a door opened onto the atmosphere neither drains the ship nor sounds a breach")
    void anExteriorDoorInOpenAirDoesNotDrainTheShip() {
        ambientPascals = AtmosphereTuning.SEA_LEVEL_PASCALS;
        build(FAST, true);
        double before = settle();
        double interiorBefore = pressureOf(INTERIOR);

        assertTrue(decompression.overrideDoor(handle, outerDoor, stamp()).isAccepted());
        for (int i = 0; i < 60; i++) {
            step();
            assertTrue(decompression.last(SHIP).orElseThrow().sources().isEmpty(),
                    "no pressure difference, so no decompression source on tick " + i);
        }

        assertTrue(outerOpen(), "the door is open");
        assertEquals(0.0, vacuumLoss, 0.0, "nothing left the ship");
        assertEquals(before, totalMoles(), 1.0e-9, "every mole is still aboard");
        assertEquals(interiorBefore, pressureOf(INTERIOR), 1.0, "the ship kept its air");
        assertEquals(AtmosphereTuning.SEA_LEVEL_PASCALS, pressureOf(LOCK), 1.0,
                "the lock sits at ambient with its door open");
    }

    @Test
    @DisplayName("open air: only the excess over ambient vents, the ledger closes, and the rush is reported")
    void anOverPressurisedRoomVentsDownToAmbientOnly() {
        ambientPascals = AtmosphereTuning.SEA_LEVEL_PASCALS;
        build(FAST, true);
        gas.install(SHIP, List.of(
                new CompartmentGasRecord(
                        LOCK_AIR,
                        LOCK_CELLS,
                        AtmosphereTuning.defaults().nominalAtmosphere(LOCK_CELLS * 3)),
                new CompartmentGasRecord(
                        INTERIOR_AIR,
                        INTERIOR_CELLS,
                        AtmosphereTuning.defaults().nominalAtmosphere(INTERIOR_CELLS))));
        double before = settle();
        assertTrue(pressureOf(LOCK) > 2.5 * AtmosphereTuning.SEA_LEVEL_PASCALS);

        assertTrue(decompression.overrideDoor(handle, outerDoor, stamp()).isAccepted());
        step();
        step();
        assertFalse(decompression.last(SHIP).orElseThrow().sources().isEmpty(),
                "a real pressure difference still decompresses");
        for (int i = 0; i < 400; i++) {
            step();
        }

        assertEquals(AtmosphereTuning.SEA_LEVEL_PASCALS, pressureOf(LOCK), 100.0,
                "the lock settles at ambient, not at vacuum");
        assertTrue(vacuumLoss > 0.0, "the excess left through the door");
        assertEquals(before, totalMoles() + vacuumLoss, 1.0e-6, "and the ledger closes");
        assertTrue(decompression.last(SHIP).orElseThrow().sources().isEmpty(),
                "the effect ends once the difference has gone");
    }

    @Test
    @DisplayName("open air: an evacuated lock is still refused its outer door by the interlock")
    void anEvacuatedLockStillRefusesItsOuterDoorInOpenAir() {
        ambientPascals = AtmosphereTuning.SEA_LEVEL_PASCALS;
        build(FAST, true);
        evacuateTheLock();

        assertEquals(
                DoorRequestFault.PRESSURE_INTERLOCK,
                decompression
                        .requestDoor(
                                handle,
                                outerDoor,
                                dev.voidcraft.model.atmosphere.DoorControlCommand.OPEN,
                                stamp())
                        .fault()
                        .orElseThrow(),
                "a real differential across the hull door is still refused");
    }

    @Test
    @DisplayName("space: an open exterior door still vents the lock to nothing, with a decompression source")
    void anExteriorDoorInSpaceStillVents() {
        double before = settle();

        assertTrue(decompression.overrideDoor(handle, outerDoor, stamp()).isAccepted());
        step();
        step();
        assertTrue(decompression.last(SHIP).orElseThrow().sources().stream()
                        .anyMatch(source -> source.vacuum()),
                "the breach is reported as venting to vacuum");
        for (int i = 0; i < 400; i++) {
            step();
        }

        assertTrue(pressureOf(LOCK) < 100.0, "the lock is empty: " + pressureOf(LOCK));
        assertEquals(before, totalMoles() + vacuumLoss, 1.0e-6, "the ledger closes");
        assertTrue(vacuumLoss > 0.0);
    }

    @Test
    @DisplayName("leaving the atmosphere with a door open: a sleeping open door wakes and vents in space")
    void aDoorLeftOpenVentsOnceTheShipIsInSpace() {
        ambientPascals = AtmosphereTuning.SEA_LEVEL_PASCALS;
        build(FAST, true);
        settle();
        assertTrue(decompression.overrideDoor(handle, outerDoor, stamp()).isAccepted());
        for (int i = 0; i < 30; i++) {
            step();
        }
        assertEquals(0.0, vacuumLoss, 0.0, "nothing vented while landed");
        double landed = totalMoles();

        ambientPascals = 0.0;
        for (int i = 0; i < 400; i++) {
            step();
        }

        assertTrue(pressureOf(LOCK) < 100.0, "once in space the lock empties: " + pressureOf(LOCK));
        assertEquals(landed, totalMoles() + vacuumLoss, 1.0e-6, "the ledger closes");
    }
    @Test
    @DisplayName("and gets aboard: the lock repressurises and opens inward without venting the ship")
    void aFullInwardCycleRunsAndReseals() {
        evacuateTheLock();
        double interiorBefore = pressureOf(INTERIOR);
        assertTrue(interiorBefore > 90_000.0, "the ship starts habitable");

        cycle(AirlockSide.INTERIOR);
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 12), "the lock repressurises and unlocks inward");

        assertTrue(innerOpen());
        assertFalse(outerOpen(), "the outer door was closed before the inner one opened");
        double lost = interiorBefore - pressureOf(INTERIOR);
        assertTrue(lost > 0.0, "the lock was filled from the ship, so the ship did give something");
        assertTrue(lost < interiorBefore * 0.05,
                "but filling a two-cell lock from a sixty-four-cell room costs about three per "
                        + "cent, not a room: lost " + lost + " Pa of " + interiorBefore);
        assertTrue(runUntil(AirlockPhase.IDLE, 20));
    }

    @Test
    @DisplayName("the ledger balances across a full cycle in both directions")
    void theLedgerBalancesAcrossAWholeCycle() {
        double before = settle();

        cycle(AirlockSide.EXTERIOR);
        runUntil(AirlockPhase.IDLE, 40);
        cycle(AirlockSide.INTERIOR);
        runUntil(AirlockPhase.IDLE, 40);

        double after = totalMoles();
        assertEquals(
                before + lifeSupportAdded,
                after + lifeSupportRemoved + vacuumLoss,
                1.0e-6,
                "every mole is accounted: the pump conserves and the vent is reported");
        assertTrue(vacuumLoss > 0.0, "a cycle to vacuum does lose the gas left in the lock");
        assertTrue(vacuumLoss < 1.0,
                "and it is the evacuated remainder, not a room's worth: " + vacuumLoss);
    }

    @Test
    @DisplayName("the pump never conjures gas: what the lock gains the ship loses")
    void thePumpIsAConservedTransfer() {
        evacuateTheLock();
        double before = settle();

        cycle(AirlockSide.INTERIOR);
        run(1);

        assertTrue(status().pumpedMoles() > 0.0, "the pump moved something");
        assertEquals(before, totalMoles(), 1.0e-9, "and it came from the compartment next door");
    }

    @Test
    @DisplayName("an over-pressurised lock is pushed back into the ship, not left to stall")
    void anOverPressurisedLockPumpsTheOtherWay() {
        gas.install(SHIP, List.of(
                new CompartmentGasRecord(
                        LOCK_AIR,
                        LOCK_CELLS,
                        AtmosphereTuning.defaults().nominalAtmosphere(LOCK_CELLS * 3)),
                new CompartmentGasRecord(
                        INTERIOR_AIR,
                        INTERIOR_CELLS,
                        AtmosphereTuning.defaults().nominalAtmosphere(INTERIOR_CELLS))));
        step();
        double before = settle();
        assertTrue(pressureOf(LOCK) > pressureOf(INTERIOR) * 2.0);

        cycle(AirlockSide.INTERIOR);

        assertTrue(runUntil(AirlockPhase.UNLOCKED, 12),
                "the pump runs both ways, so the cycle still converges");
        assertTrue(pressureOf(LOCK) < pressureOf(INTERIOR) * 1.2);
        assertEquals(before, totalMoles(), 1.0e-6, "and the gas went into the ship, not out of it");
    }

    @Test
    @DisplayName("a cycle that spends a tick closing the far door is still powered on the next one")
    void everyEqualisingTickReservesItsWatts() {
        // The inner door is open when the cycle starts, so the first equalising tick closes it and
        // pumps nothing. The tick after that must already have watts: a reservation is made in P3
        // from what the last solve asked for, and a gap there reads as a brown-out that never was.
        assertTrue(decompression.requestDoor(
                handle, innerDoor, dev.voidcraft.model.atmosphere.DoorControlCommand.OPEN, stamp())
                .isAccepted());
        for (int index = 0; index < 4; index++) {
            step();
        }
        assertTrue(innerOpen(), "the far door starts open, so the cycle has to shut it first");

        cycle(AirlockSide.EXTERIOR);
        List<AirlockStall> seen = new ArrayList<>();
        for (int index = 0; index < 16 && status().phase() != AirlockPhase.UNLOCKED; index++) {
            step();
            seen.add(status().stall());
        }

        assertEquals(AirlockPhase.UNLOCKED, status().phase(), "the cycle finished: " + seen);
        assertFalse(seen.contains(AirlockStall.UNPOWERED),
                "the pump was never unpowered; only the reservation would have been missing: "
                        + seen);
    }

    @Test
    @DisplayName("parked locks do not spend the budget a cycling one needs")
    void parkedLocksDoNotSpendTheBudget() {
        for (int index = 0; index < FAST.maximumAirlocksPerShip(); index++) {
            registerSpareController(new BlockCell(20 + index, 0, 0));
        }

        cycle(AirlockSide.EXTERIOR);
        run(1);

        assertEquals(
                FAST.maximumAirlocksPerShip() + 1,
                airlocks.last(SHIP).orElseThrow().airlocks().size(),
                "a parked lock costs a row, not a place in the queue");
        assertFalse(airlocks.last(SHIP).orElseThrow().exhausted());
        assertEquals(AirlockPhase.EQUALISING, status().phase());
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 8), "and the one lock with work still runs");
    }

    @Test
    @DisplayName("more cycling locks than the budget are deferred by name, then served")
    void anOverBudgetLockIsDeferredRatherThanDropped() {
        // Cycling without a pending request: a controller that came off disk mid-cycle is active
        // on its persisted phase alone, which is also how a ship gets more active locks than the
        // intake will hold requests for.
        for (int index = 0; index < FAST.maximumAirlocksPerShip(); index++) {
            registerSpareController(
                    new BlockCell(20 + index, 0, 0),
                    new AirlockExtension(AirlockPhase.EQUALISING, AirlockSide.INTERIOR, 0));
        }
        cycle(AirlockSide.EXTERIOR);

        run(1);
        AirlockShipView first = airlocks.last(SHIP).orElseThrow();
        assertEquals(FAST.maximumAirlocksPerShip() + 1, first.airlocks().size(),
                "every controller gets a row, served or not");
        assertTrue(first.exhausted(), "seventeen locks with work, sixteen served");
        assertEquals(
                1,
                first.airlocks().stream()
                        .filter(row -> row.stall() == AirlockStall.BUDGET_DEFERRED)
                        .count(),
                "the one that waited says so rather than vanishing");

        // The cursor rotates, so whoever waited is served next tick rather than never.
        run(1);
        assertTrue(
                airlocks.last(SHIP).orElseThrow().airlocks().stream()
                        .noneMatch(row -> row.stall() == AirlockStall.BUDGET_DEFERRED),
                "a deferred lock is served on a later tick, not starved");
    }

    @Test
    @DisplayName("a contended commit does not stop the cycle's clock")
    void aContendedCommitDoesNotFreezeTheCycle() {
        cycle(AirlockSide.EXTERIOR);
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 8));
        assertTrue(outerOpen());

        // Something else writes the controller between P6 and P8 on every tick — damage control
        // work during a firefight, which is exactly when the lock has to shut. The hold clock only
        // advances through the airlock's own write, so a commit that never lands is a door that
        // never closes.
        for (int index = 0; index < 16; index++) {
            contendedStep();
        }

        assertNotEquals(AirlockPhase.UNLOCKED, status().phase(),
                "the hold expired despite the contention");
        assertTrue(runUntil(AirlockPhase.IDLE, 16));
        assertFalse(outerOpen());
    }

    // ---------------------------------------------------------------- refusals

    @Test
    @DisplayName("starving the pump stalls the cycle in a defined, reported state")
    void powerStarvationStallsTheCycle() {
        openTheBreaker();
        cycle(AirlockSide.EXTERIOR);

        AirlockStatus stalled = run(1);

        assertEquals(AirlockPhase.EQUALISING, stalled.phase());
        assertEquals(AirlockStall.UNPOWERED, stalled.stall());
        assertEquals(FAST.pumpWatts(), stalled.demandWatts());
        assertEquals(0, stalled.servedWatts());
        assertEquals(0.0, stalled.pumpedMoles(), 1.0e-12);

        run(4);
        assertEquals(AirlockPhase.EQUALISING, status().phase(),
                "a starved cycle does not quietly complete");
        assertFalse(outerOpen());

        closeTheBreaker();
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 10), "and resumes when the watts come back");
    }

    @Test
    @DisplayName("a lock whose neighbour has no air to spare stalls rather than emptying it")
    void anExhaustedShipCannotPressuriseTheLock() {
        gas.install(SHIP, List.of(
                new CompartmentGasRecord(LOCK_AIR, LOCK_CELLS, CompartmentAtmosphere.VACUUM),
                new CompartmentGasRecord(
                        INTERIOR_AIR,
                        INTERIOR_CELLS,
                        CompartmentAtmosphere.of(
                                thinInteriorMoles(), AtmosphereTuning.EARTH_OXYGEN_FRACTION))));
        cycle(AirlockSide.INTERIOR);

        AirlockStatus stalled = run(1);

        assertEquals(AirlockStall.NO_RESERVE, stalled.stall());
        assertEquals(AirlockPhase.EQUALISING, stalled.phase());
        assertFalse(innerOpen());
    }

    @Test
    @DisplayName("a controller in an ordinary room abandons the cycle and says why")
    void aControllerThatIsNotInALockSaysSo() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, ++topologyVersion)
                .room(LOCK, LOCK_CELLS, LOCK_AIR)
                .room(INTERIOR, INTERIOR_CELLS, INTERIOR_AIR)
                .doorAt(false, false, List.of(INNER_DOOR_CELL), LOCK, INTERIOR)
                .build());
        cycle(AirlockSide.EXTERIOR);

        AirlockStatus refused = run(1);

        assertEquals(AirlockStall.NOT_AN_AIRLOCK, refused.stall());
        assertEquals(AirlockPhase.IDLE, refused.phase(),
                "the cycle is abandoned rather than frozen mid-flight");
    }

    @Test
    @DisplayName("a damaged controller stalls without moving a door")
    void aDamagedControllerStalls() {
        cycle(AirlockSide.EXTERIOR);
        destroy(controller);

        AirlockStatus damaged = run(1);

        assertEquals(AirlockStall.DAMAGED, damaged.stall());
        assertFalse(outerOpen());
    }

    @Test
    @DisplayName("a dirty topology freezes the cycle rather than guessing at it")
    void aDirtyTopologyFreezesTheCycle() {
        cycle(AirlockSide.EXTERIOR);
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, ++topologyVersion)
                .room(LOCK, LOCK_CELLS, LOCK_AIR)
                .room(INTERIOR, INTERIOR_CELLS, INTERIOR_AIR)
                .doorAt(false, false, List.of(INNER_DOOR_CELL), LOCK, INTERIOR)
                .doorAt(false, true, List.of(OUTER_DOOR_CELL), LOCK)
                .dirty()
                .build());

        AirlockStatus frozen = run(1);

        assertEquals(AirlockStall.NO_TOPOLOGY, frozen.stall());
        assertEquals(AirlockPhase.EQUALISING, frozen.phase());
        assertFalse(outerOpen());
    }

    @Test
    @DisplayName("the interlock refuses the inner door while the lock is evacuated")
    void theInterlockRefusesTheInnerDoorOfAnEvacuatedLock() {
        evacuateTheLock();

        assertEquals(
                DoorRequestFault.PRESSURE_INTERLOCK,
                decompression
                        .requestDoor(
                                handle,
                                innerDoor,
                                dev.voidcraft.model.atmosphere.DoorControlCommand.OPEN,
                                stamp())
                        .fault()
                        .orElseThrow(),
                "an admitted crew request is answered at once with the reason");
    }

    @Test
    @DisplayName("the override opens that same door, and the interlock names the override")
    void theOverrideOpensWhatTheInterlockRefused() {
        evacuateTheLock();

        assertTrue(decompression.overrideDoor(handle, innerDoor, stamp()).isAccepted());
        step();

        assertTrue(innerOpen(), "a hand crank opens a door no motor would have been given watts for");
    }

    @Test
    @DisplayName("the override needs no watts at all")
    void theOverrideNeedsNoWatts() {
        evacuateTheLock();
        openTheBreaker();

        assertTrue(decompression.overrideDoor(handle, innerDoor, stamp()).isAccepted());
        step();

        assertTrue(innerOpen(), "the ship it exists for is the one whose reactor is out");
    }

    // ---------------------------------------------------------------- interruptions

    @Test
    @DisplayName("a request for the other side mid-equalisation redirects the cycle")
    void aMidEqualisationRedirectIsTaken() {
        // Starved, so the cycle stays in EQUALISING long enough for its clock to be worth reading.
        openTheBreaker();
        cycle(AirlockSide.EXTERIOR);
        int stalledFor = run(3).ticksInPhase();
        assertEquals(AirlockSide.EXTERIOR, status().target());
        assertTrue(stalledFor >= 3);

        cycle(AirlockSide.INTERIOR);
        AirlockStatus redirected = run(1);

        assertEquals(AirlockSide.INTERIOR, redirected.target());
        assertEquals(AirlockPhase.EQUALISING, redirected.phase());
        assertTrue(redirected.ticksInPhase() < stalledFor, "a redirect restarts the cycle's clock");
    }

    @Test
    @DisplayName("a request for the other side while unlocked reseals first")
    void aRedirectWhileUnlockedResealsFirst() {
        cycle(AirlockSide.EXTERIOR);
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 8));

        cycle(AirlockSide.INTERIOR);
        run(1);

        assertEquals(AirlockSide.INTERIOR, status().target());
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 20));
        assertFalse(outerOpen(), "the door onto space is shut before the one inward opens");
        assertTrue(innerOpen());
    }

    @Test
    @DisplayName("asking again for the side already open holds the door instead of restarting")
    void askingAgainHoldsTheDoor() {
        cycle(AirlockSide.EXTERIOR);
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 8));
        run(2);
        int held = status().ticksInPhase();
        assertTrue(held > 0);

        cycle(AirlockSide.EXTERIOR);
        run(1);

        assertEquals(AirlockPhase.UNLOCKED, status().phase());
        assertEquals(1, status().ticksInPhase(),
                "the hold clock restarted at zero and then advanced one tick, from " + held);
    }

    @Test
    @DisplayName("someone standing in the doorway stops the reseal instead of being shut in")
    void anObstructedResealIsReportedAndRetried() {
        cycle(AirlockSide.EXTERIOR);
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 8));
        entities.obstructed = OUTER_DOOR_CELL;

        run(FAST.unlockedHoldTicks() + 6);

        assertEquals(AirlockPhase.RESEALING, status().phase());
        assertTrue(outerOpen(), "the door does not close on a person standing in it");
        assertEquals(AirlockStall.DOOR_REFUSED, status().stall(),
                "and the cycle says so: the intake took the request, the door system refused it");

        entities.obstructed = null;
        assertTrue(runUntil(AirlockPhase.IDLE, 12), "and closes once they step clear");
        assertFalse(outerOpen());
    }

    @Test
    @DisplayName("the crew member who started a cycle can walk away from it")
    void aCycleFinishesWithoutItsOperator() {
        cycle(AirlockSide.EXTERIOR);
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 8));

        // Nothing else is ever submitted: no second command, no release, no presence.
        assertTrue(runUntil(AirlockPhase.IDLE, 20),
                "a lock that waited to be told to close would stay open forever");
    }

    // ---------------------------------------------------------------- persistence

    @Test
    @DisplayName("the phase survives a restart, and a held-open door is resealed rather than held")
    void aRestartMidCycleRecoversToADefinedState() {
        cycle(AirlockSide.EXTERIOR);
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 8));
        assertTrue(outerOpen());

        restart();

        AirlockStatus recovered = run(1);
        assertEquals(AirlockPhase.RESEALING, recovered.phase(),
                "a restart never leaves a door held open on a timer nobody is watching");
        assertTrue(runUntil(AirlockPhase.IDLE, 12));
        assertFalse(outerOpen());
    }

    @Test
    @DisplayName("a restart mid-equalisation resumes the same cycle toward the same side")
    void aRestartMidEqualisationResumes() {
        openTheBreaker();
        cycle(AirlockSide.EXTERIOR);
        run(1);
        assertEquals(AirlockPhase.EQUALISING, status().phase());

        restart();
        closeTheBreaker();

        assertEquals(AirlockPhase.EQUALISING, run(1).phase());
        assertEquals(AirlockSide.EXTERIOR, status().target());
        assertTrue(runUntil(AirlockPhase.UNLOCKED, 10));
    }

    // ---------------------------------------------------------------- reporting

    @Test
    @DisplayName("a parked lock costs nothing and reports nothing it did not look up")
    void aParkedLockDoesNoWork() {
        AirlockStatus parked = run(1);

        assertEquals(AirlockPhase.IDLE, parked.phase());
        assertEquals(AirlockStall.NONE, parked.stall());
        assertEquals(0, parked.demandWatts());
        assertTrue(parked.lock().isEmpty(),
                "an idle controller resolves no topology, so it reports none");
        assertEquals(InterlockVerdict.NOT_EVALUATED, parked.interlock().verdict());
    }

    @Test
    @DisplayName("a cycling lock reports its rooms, its doors and the interlock's own numbers")
    void aCyclingLockReportsItsDecision() {
        cycle(AirlockSide.EXTERIOR);
        AirlockStatus status = run(1);

        assertEquals(LOCK, status.lock().orElseThrow());
        assertEquals(INTERIOR, status.interior().orElseThrow());
        assertTrue(status.interiorDoor().isPresent());
        assertTrue(status.exteriorDoor().isPresent());
        assertEquals(
                airlocks.interlockThresholdPascals(),
                status.interlock().thresholdPascals(),
                1.0e-9);
        assertNotEquals(InterlockVerdict.NOT_EVALUATED, status.interlock().verdict());
    }

    @Test
    @DisplayName("the shipped tuning really does finish a cycle")
    void theProductionTuningCompletesACycle() {
        build(AirlockTuning.defaults(), true);

        cycle(AirlockSide.EXTERIOR);

        assertTrue(runUntil(AirlockPhase.UNLOCKED, 200),
                "2 mol/tick empties a two-cell lock in about two seconds");
        assertTrue(runUntil(AirlockPhase.IDLE, 400));
    }

    // ---------------------------------------------------------------- intake refusals

    @Test
    @DisplayName("a cycle request naming something that is not a controller is refused")
    void nonControllerTargetsAreRefused() {
        assertEquals(
                AirlockRequestFault.NOT_AN_AIRLOCK_CONTROLLER,
                airlocks.requestCycle(handle, innerDoor, AirlockSide.EXTERIOR, stamp())
                        .fault()
                        .orElseThrow());
        assertEquals(
                AirlockRequestFault.COMPONENT_UNKNOWN,
                airlocks.requestCycle(handle, new ComponentKey(9_999L), AirlockSide.EXTERIOR, stamp())
                        .fault()
                        .orElseThrow());
    }

    @Test
    @DisplayName("a superseded incarnation is refused rather than served")
    void aSupersededEpochIsRefused() {
        ShipHandle stale = new ShipHandle(SHIP, ShipEpoch.INITIAL);

        assertEquals(
                AirlockRequestFault.EPOCH_SUPERSEDED,
                airlocks.requestCycle(stale, controller, AirlockSide.EXTERIOR, stamp())
                        .fault()
                        .orElseThrow());
    }

    @Test
    @DisplayName("the last request in a tick decides which way one lock runs")
    void theLastRequestInATickWins() {
        assertTrue(airlocks.requestCycle(handle, controller, AirlockSide.INTERIOR, stamp())
                .isAccepted());
        assertTrue(airlocks.requestCycle(handle, controller, AirlockSide.EXTERIOR, stamp())
                .isAccepted());

        assertEquals(AirlockSide.EXTERIOR, run(1).target());
    }

    // ---------------------------------------------------------------- harness

    private void build(AirlockTuning tuning, boolean pressurised) {
        tick = 0L;
        topologyVersion = 1L;
        vacuumLoss = 0.0;
        lifeSupportAdded = 0.0;
        lifeSupportRemoved = 0.0;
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
        ExteriorAirPort exteriorAir = ship -> ambientPascals;
        gas = new CompartmentAtmosphereSystem(
                topology, registry, allocation, AtmosphereTuning.defaults(), Optional.empty(),
                exteriorAir);
        entities = new ObstructionPort();
        decompression = new DecompressionSystem(
                registry,
                topology,
                this::mutateDoor,
                gas,
                allocation,
                new FixedStatePort(),
                entities,
                DecompressionTuning.defaults(),
                exteriorAir);
        airlocks = new AirlockSystem(
                registry,
                topology,
                gas,
                allocation,
                decompression,
                decompression,
                tuning,
                DecompressionTuning.defaults().pressureInterlockThresholdPascals(),
                exteriorAir);
        admit();

        publishedInnerOpen = false;
        publishedOuterOpen = false;
        publish();
        innerDoor = registerDoor(INNER_DOOR_CELL);
        outerDoor = registerDoor(OUTER_DOOR_CELL);
        controller = registry.register(
                SHIP,
                AtmosphereTypes.AIRLOCK_CONTROLLER,
                new ComponentPlacement(CONTROLLER_CELL, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(AirlockExtension.PARKED),
                ComponentCause.DISCOVERY,
                stamp()).orElseThrow().key();
        registerPower(PowerTypes.GENERATOR, new BlockCell(0, 1, 1), 1_024);
        registerPower(PowerTypes.BREAKER, new BlockCell(0, 0, 1), 0);
        registerPower(PowerTypes.CONDUIT, new BlockCell(1, 0, 1), 0);
        registerPower(PowerTypes.CONDUIT, new BlockCell(-1, 0, 1), 0);
        registerPower(PowerTypes.CONDUIT, new BlockCell(0, -1, 1), 0);
        gas.install(SHIP, List.of(
                new CompartmentGasRecord(
                        LOCK_AIR,
                        LOCK_CELLS,
                        pressurised
                                ? AtmosphereTuning.defaults().nominalAtmosphere(LOCK_CELLS)
                                : CompartmentAtmosphere.VACUUM),
                new CompartmentGasRecord(
                        INTERIOR_AIR,
                        INTERIOR_CELLS,
                        AtmosphereTuning.defaults().nominalAtmosphere(INTERIOR_CELLS))));
    }

    /** Ask the cycle for a side, the way an admitted station command does. */
    private void cycle(AirlockSide side) {
        assertTrue(
                airlocks.requestCycle(handle, controller, side, stamp()).isAccepted(),
                "the intake took the request");
    }

    /** Advance {@code ticks} whole server ticks and answer the controller's final status. */
    private AirlockStatus run(int ticks) {
        for (int index = 0; index < ticks; index++) {
            step();
        }
        return status();
    }

    /** Advance until the cycle reaches a phase, or give up after a bounded number of ticks. */
    private boolean runUntil(AirlockPhase phase, int limit) {
        for (int index = 0; index < limit; index++) {
            step();
            if (phaseOrNull() == phase) {
                return true;
            }
        }
        return phaseOrNull() == phase;
    }

    /** The controller's phase, or null before the first solve has published anything. */
    private AirlockPhase phaseOrNull() {
        return airlocks.last(SHIP)
                .flatMap(view -> view.airlocks().stream()
                        .filter(row -> row.controller().equals(controller))
                        .findFirst())
                .map(AirlockStatus::phase)
                .orElse(null);
    }

    private void step() {
        step(false);
    }

    /** One tick, with something else writing the controller between the solve and the commit. */
    private void contendedStep() {
        step(true);
    }

    private void step(boolean contend) {
        TickStamp stamp = stamp();
        powerTopology.pumpTopology();
        gas.declareDemand(handle, stamp);
        decompression.declareBulkheadDemand(handle, stamp);
        airlocks.declareDemand(handle, stamp);
        allocation.solve(handle, stamp);
        AtmosphereShipView gasView = gas.solve(handle, stamp).orElseThrow();
        if (gasView.solvable()) {
            vacuumLoss += gasView.vacuumLossMoles();
            lifeSupportAdded += gasView.lifeSupportAddedMoles();
            lifeSupportRemoved += gasView.lifeSupportRemovedMoles();
        }
        decompression.solve(handle, stamp);
        airlocks.solve(handle, stamp);
        if (contend) {
            ComponentRecord current = registry.get(controller, SHIP).orElseThrow();
            registry.update(
                    controller,
                    SHIP,
                    current.revision(),
                    new ComponentHealth(Math.max(1, current.health().current() - 1), 100),
                    current.operatingState(),
                    current.extension(),
                    ComponentCause.DAMAGE,
                    stamp);
        }
        decompression.commit(handle, stamp);
        airlocks.commit(handle, stamp);
        republish();
    }

    /**
     * One quiet tick, then the ship's total in moles and a fresh ledger.
     *
     * <p>{@code install} stages parcels that the next solve reconciles onto the published view, so
     * "what the ship holds" is not answerable until one tick has run — and the accumulated ledger
     * from that reconciliation belongs to the fixture rather than to the cycle under test.
     *
     * @return the ship's total amount of substance, in moles
     */
    private double settle() {
        step();
        vacuumLoss = 0.0;
        lifeSupportAdded = 0.0;
        lifeSupportRemoved = 0.0;
        return totalMoles();
    }

    /** Pump the lock down without exercising the cycle, so a test can start from vacuum. */
    private void evacuateTheLock() {
        gas.install(SHIP, List.of(
                new CompartmentGasRecord(LOCK_AIR, LOCK_CELLS, CompartmentAtmosphere.VACUUM),
                new CompartmentGasRecord(
                        INTERIOR_AIR,
                        INTERIOR_CELLS,
                        AtmosphereTuning.defaults().nominalAtmosphere(INTERIOR_CELLS))));
        step();
    }

    /** P4's job: the aperture's published state follows the committed door components. */
    private void republish() {
        boolean inner = doorOpen(innerDoor);
        boolean outer = doorOpen(outerDoor);
        if (inner == publishedInnerOpen && outer == publishedOuterOpen) {
            return;
        }
        publishedInnerOpen = inner;
        publishedOuterOpen = outer;
        topologyVersion++;
        publish();
    }

    private void publish() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, topologyVersion)
                .room(LOCK, LOCK_CELLS, LOCK_AIR)
                .room(INTERIOR, INTERIOR_CELLS, INTERIOR_AIR)
                .doorAt(publishedInnerOpen, false, List.of(INNER_DOOR_CELL), LOCK, INTERIOR)
                .doorAt(publishedOuterOpen, true, List.of(OUTER_DOOR_CELL), LOCK)
                .build());
    }

    private AirlockStatus status() {
        AirlockShipView view = airlocks.last(SHIP).orElseThrow();
        return view.airlocks().stream()
                .filter(row -> row.controller().equals(controller))
                .findFirst()
                .orElseThrow();
    }

    private boolean innerOpen() {
        return doorOpen(innerDoor);
    }

    private boolean outerOpen() {
        return doorOpen(outerDoor);
    }

    private boolean doorOpen(ComponentKey key) {
        return ((DoorExtension) registry.get(key, SHIP).orElseThrow().extension().orElseThrow())
                .open();
    }

    private double pressureOf(CompartmentId compartment) {
        return gas.status(SHIP, compartment).orElseThrow().pressurePascals();
    }

    private double totalMoles() {
        return gas.gasRecords(SHIP).stream()
                .mapToDouble(record -> record.gas().totalMoles())
                .sum();
    }

    /** Just under the reserve floor, so the pump has nothing it is allowed to take. */
    private static double thinInteriorMoles() {
        AtmosphereTuning tuning = AtmosphereTuning.defaults();
        return (FAST.minimumInteriorPressurePascals() - 1_000.0)
                * INTERIOR_CELLS / tuning.molarPressurePerCubicMetre();
    }

    private void openTheBreaker() {
        setBreaker(false);
    }

    private void closeTheBreaker() {
        setBreaker(true);
    }

    private void setBreaker(boolean closed) {
        for (ComponentRecord record : registry.recordsOf(SHIP)) {
            if (!PowerTypes.BREAKER.equals(record.typeId())) {
                continue;
            }
            PowerLinkExtension link = (PowerLinkExtension) record.extension().orElseThrow();
            registry.update(
                    record.key(),
                    SHIP,
                    record.revision(),
                    record.health(),
                    record.operatingState(),
                    Optional.of(new PowerLinkExtension(
                            link.typeId(), link.declaredCapacity(), link.linkCapacity(), closed)),
                    ComponentCause.EXPLICIT_MUTATION,
                    stamp());
        }
    }

    /** Drop and re-admit every system, keeping only what a save file would have kept. */
    private void restart() {
        List<ComponentRecord> saved = registry.recordsOf(SHIP);
        registry.dropLiveState(SHIP);
        List<CompartmentGasRecord> savedGas = gas.gasRecords(SHIP);
        airlocks = new AirlockSystem(
                registry, topology, gas, allocation, decompression, decompression,
                airlocks.tuning(),
                DecompressionTuning.defaults().pressureInterlockThresholdPascals());
        admit();
        registry.restoreShip(SHIP, saved);
        gas.install(SHIP, savedGas);
    }

    /** Another controller somewhere harmless, to fill the per-ship budget. */
    private ComponentKey registerSpareController(BlockCell cell) {
        return registerSpareController(cell, AirlockExtension.PARKED);
    }

    private ComponentKey registerSpareController(BlockCell cell, AirlockExtension extension) {
        return registry.register(
                SHIP,
                AtmosphereTypes.AIRLOCK_CONTROLLER,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.DISCOVERY,
                stamp()).orElseThrow().key();
    }

    private ComponentKey registerDoor(BlockCell cell) {
        return registry.register(
                SHIP,
                AtmosphereTypes.DOOR,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(DoorExtension.CLOSED),
                ComponentCause.DISCOVERY,
                stamp()).orElseThrow().key();
    }

    private void registerPower(ComponentTypeId type, BlockCell cell, int declared) {
        registry.register(
                SHIP,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 4_096, true)),
                ComponentCause.EXPLICIT_MUTATION,
                stamp());
    }

    private void destroy(ComponentKey key) {
        ComponentRecord record = registry.get(key, SHIP).orElseThrow();
        registry.update(
                record.key(),
                SHIP,
                record.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                record.extension(),
                ComponentCause.DAMAGE,
                stamp());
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
            decompression.onLifecycleTransition(transition);
            airlocks.onLifecycleTransition(transition);
        }
        handle = active;
    }

    private TickStamp stamp() {
        return new TickStamp(++tick);
    }

    /** A door port that can be told one cell is blocked, so a reseal has someone to refuse for. */
    private static final class ObstructionPort implements DecompressionEntityPort {

        private BlockCell obstructed;

        @Override
        public DecompressionCandidateBatch candidates(
                ShipHandle ship,
                ShipFrame frame,
                ModelPoint source,
                double radiusMetres,
                int limit) {
            return new DecompressionCandidateBatch(List.of(), false);
        }

        @Override
        public boolean bulkheadObstructed(ShipHandle ship, ShipFrame frame, BlockCell cell) {
            return cell.equals(obstructed);
        }

        @Override
        public boolean applyVelocityChange(
                ShipHandle ship,
                ShipFrame frame,
                DecompressionEntityKey entity,
                ModelVector velocityChangeModel) {
            return false;
        }
    }

    /** A still ship at the origin: decompression needs a frame and nothing here moves. */
    private static final class FixedStatePort implements ShipStatePort {

        private final ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0);

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return ShipResult.of(frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("the airlock only reads the P1 frame");
        }
    }
}
