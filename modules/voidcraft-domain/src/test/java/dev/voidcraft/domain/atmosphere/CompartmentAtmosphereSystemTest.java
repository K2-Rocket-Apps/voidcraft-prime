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
import dev.voidcraft.model.atmosphere.AtmosphereDegradeReason;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentGasRecord;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #29: bounded flow over published topology, life support that only works on real delivered
 * watts, split/merge conservation, sleeping, degradation, and the durable rebinding contract.
 */
class CompartmentAtmosphereSystemTest {

    private static final ShipKey SHIP = new ShipKey(29L);
    private static final AtmosphereTuning TUNING = AtmosphereTuning.defaults();
    private static final CompartmentId A = new CompartmentId(1L);
    private static final CompartmentId B = new CompartmentId(2L);
    private static final CompartmentId C = new CompartmentId(3L);
    private static final CompartmentId D = new CompartmentId(4L);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerNetworkSystem powerTopology;
    private PowerAllocationSystem allocation;
    private AtmosphereTopologyStub topology;
    private CompartmentAtmosphereSystem atmosphere;
    private ShipHandle handle;
    private long tick = 1L;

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
        atmosphere = new CompartmentAtmosphereSystem(
                topology, registry, allocation, TUNING, Optional.empty());
        admit();
    }

    private void admit() {
        ShipHandle untracked = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(SHIP, untracked.epoch().next());
        ShipHandle active = new ShipHandle(SHIP, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED,
                ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        for (ShipLifecycleTransition transition : List.of(appear, activate)) {
            powerTopology.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
            atmosphere.onLifecycleTransition(transition);
        }
        handle = active;
    }

    // ---------------------------------------------------------------- discovery and flow

    @Test
    @DisplayName("a newly discovered ship's rooms start habitable rather than in vacuum")
    void discoveredRoomsStartAtNominal() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        assertEquals(TUNING.nominalPressurePascals(), pressure(A), 1e-6);
        assertEquals(TUNING.nominalOxygenFraction(), status(A).oxygenFraction(), 1e-9);
    }

    @Test
    @DisplayName("gas moves through an open door until the two rooms are at the same pressure")
    void openDoorEqualizesTwoRooms() {
        publishTwoRooms(ConnectionKind.DOOR, true);
        solve();
        atmosphere.install(SHIP, List.of(
                new CompartmentGasRecord(cell(0), 8, TUNING.nominalAtmosphere(8)),
                new CompartmentGasRecord(cell(10), 24, CompartmentAtmosphere.VACUUM)));
        publishTwoRooms(ConnectionKind.DOOR, true, 2L);
        for (int i = 0; i < 4_000; i++) {
            solve();
        }
        assertEquals(pressure(A), pressure(B), 1.0);
        assertTrue(pressure(A) < TUNING.nominalPressurePascals(),
                "spreading one room's air over four times the volume lowers the pressure");
    }

    @Test
    @DisplayName("a closed door holds pressure indefinitely: a seal is not a slow leak")
    void closedDoorHoldsPressure() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        atmosphere.install(SHIP, List.of(
                new CompartmentGasRecord(cell(0), 8, TUNING.nominalAtmosphere(8)),
                new CompartmentGasRecord(cell(10), 24, CompartmentAtmosphere.VACUUM)));
        publishTwoRooms(ConnectionKind.DOOR, false, 2L);
        for (int i = 0; i < 500; i++) {
            solve();
        }
        assertEquals(TUNING.nominalPressurePascals(), pressure(A), 1e-6);
        assertEquals(0.0, pressure(B), 1e-9);
    }

    @Test
    @DisplayName("opening a door that was holding pressure starts the flow that tick")
    void openingADoorWakesTheConnection() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        atmosphere.install(SHIP, List.of(
                new CompartmentGasRecord(cell(0), 8, TUNING.nominalAtmosphere(8)),
                new CompartmentGasRecord(cell(10), 24, CompartmentAtmosphere.VACUUM)));
        publishTwoRooms(ConnectionKind.DOOR, false, 2L);
        solve();
        assertEquals(0.0, pressure(B), 1e-9);

        publishTwoRooms(ConnectionKind.DOOR, true, 3L);
        AtmosphereShipView view = solve();
        assertEquals(1, view.activeConnections());
        assertTrue(pressure(B) > 0.0, "the door opened, so the empty room started filling");
    }

    @Test
    @DisplayName("a breach vents the room to space and the loss is on the ledger")
    void breachVentsToSpaceAndAccountsTheLoss() {
        new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .breachedRoom(A, 6, cell(0), cell(1))
                .vent(ConnectionKind.BREACH, 4, A)
                .build();
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .breachedRoom(A, 6, cell(0), cell(1))
                .vent(ConnectionKind.BREACH, 4, A)
                .build());
        solve();
        double start = pressure(A);
        double lost = 0.0;
        for (int i = 0; i < 20_000; i++) {
            lost += solve().vacuumLossMoles();
        }
        assertTrue(pressure(A) < 1.0, "the room reached space pressure, got " + pressure(A));
        assertTrue(lost > 0.0, "venting has to appear on the ledger");
        assertTrue(start > pressure(A));
        assertTrue(status(A).breached());
    }

    // ---------------------------------------------------------------- life support and power

    @Test
    @DisplayName("ADR-0034 D3: life support with no power path moves no gas at all")
    void unpoweredLifeSupportDoesNothing() {
        publishOneEmptyRoom();
        registerLifeSupport(cell(0));
        double before = pressure(A);
        for (int i = 0; i < 200; i++) {
            solve();
        }
        assertEquals(before, pressure(A), 1e-9, "no generator, no conduit, no gas");
        assertEquals(0, status(A).lifeSupportServedWatts());
        assertEquals(1, status(A).lifeSupportUnits());
        assertTrue(status(A).lifeSupportStarved());
    }

    @Test
    @DisplayName("life support on a real powered network refills the room it stands in")
    void poweredLifeSupportRefillsItsCompartment() {
        publishOneEmptyRoom();
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(cell(0));
        solve();
        assertEquals(TUNING.lifeSupportWatts(), status(A).lifeSupportServedWatts(),
                "a unit with a room to fill draws its rated watts from the real network");
        assertFalse(status(A).lifeSupportStarved());

        for (int i = 0; i < 5_000; i++) {
            solve();
        }
        assertEquals(TUNING.nominalPressurePascals(), pressure(A), 1e-3);
        assertEquals(TUNING.nominalOxygenFraction(), status(A).oxygenFraction(), 1e-6);
        assertEquals(0, status(A).lifeSupportDemandWatts(),
                "and stops drawing entirely once the room is at target");
    }

    @Test
    @DisplayName("cutting generation stops life support, and restoring it resumes")
    void lifeSupportFollowsPowerLossAndRestoration() {
        publishOneEmptyRoom();
        ComponentRecord generator = registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(cell(0));
        for (int i = 0; i < 50; i++) {
            solve();
        }
        double withPower = pressure(A);
        assertTrue(withPower > 0.0);

        destroy(generator);
        for (int i = 0; i < 50; i++) {
            solve();
        }
        assertEquals(withPower, pressure(A), 1e-9, "a destroyed reactor stops the machine dead");
        assertEquals(0, status(A).lifeSupportServedWatts());

        // The replacement has to reach the unit physically: face-adjacent to its cell, not merely
        // somewhere on the ship. That is the point of routing life support through the real graph.
        registerPower(PowerTypes.GENERATOR, new BlockCell(0, 1, 0), 256);
        for (int i = 0; i < 50; i++) {
            solve();
        }
        assertTrue(pressure(A) > withPower, "restored power resumes the fill");
        assertEquals(TUNING.lifeSupportWatts(), status(A).lifeSupportServedWatts());
    }

    @Test
    @DisplayName("declaring twice in one tick reserves once, exactly as solving twice advances once")
    void declaringTwiceInOneTickIsIdempotent() {
        publishOneEmptyRoom();
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(cell(0));

        TickStamp stamp = stamp();
        powerTopology.pumpTopology();
        atmosphere.declareDemand(handle, stamp);
        atmosphere.declareDemand(handle, stamp);
        allocation.solve(handle, stamp);
        AtmosphereShipView view = atmosphere.solve(handle, stamp).orElseThrow();

        assertTrue(view.solvable(), "a second declaration must not take the tick down with it");
        assertEquals(TUNING.lifeSupportWatts(), status(A).lifeSupportDemandWatts(),
                "the unit asked for its rated draw once, not twice");
        assertEquals(TUNING.lifeSupportWatts(), status(A).lifeSupportServedWatts());
        assertEquals(TUNING.lifeSupportOxygenRate(), view.lifeSupportAddedMoles(),
                TUNING.lifeSupportOxygenRate() + TUNING.lifeSupportInertRate(),
                "and moved one unit's worth of gas, not two");
    }

    @Test
    @DisplayName("a unit that reserved nothing adds no capacity, however many stand in the room")
    void undeclaredUnitsAddNoCapacity() {
        publishOneEmptyRoom();
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(cell(0));

        TickStamp stamp = stamp();
        powerTopology.pumpTopology();
        atmosphere.declareDemand(handle, stamp);
        // A second unit appears between P3 and P6 — which a topology republication in P4 can do by
        // moving a unit into this room. It never reserved, so it must contribute nothing but a
        // count: an earlier revision let it double the compartment's throughput on one unit's
        // delivered watts.
        registerLifeSupport(new BlockCell(0, 1, 0));
        allocation.solve(handle, stamp);
        AtmosphereShipView view = atmosphere.solve(handle, stamp).orElseThrow();

        assertEquals(2, status(A).lifeSupportUnits(), "both units are standing in the room");
        assertEquals(TUNING.lifeSupportWatts(), status(A).lifeSupportDemandWatts(),
                "but only one of them asked for watts");
        assertEquals(
                TUNING.lifeSupportOxygenRate() + TUNING.lifeSupportInertRate(),
                view.lifeSupportAddedMoles(),
                1e-12,
                "so exactly one unit's worth of gas moved");
    }

    @Test
    @DisplayName("a disabled unit draws nothing and moves nothing even on a live network")
    void disabledLifeSupportIsInert() {
        publishOneEmptyRoom();
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        ComponentRecord unit = registerLifeSupport(cell(0));
        registry.update(
                unit.key(), SHIP, unit.revision(), unit.health(), unit.operatingState(),
                Optional.of(new LifeSupportExtension(false)), ComponentCause.EXPLICIT_MUTATION,
                stamp());
        for (int i = 0; i < 200; i++) {
            solve();
        }
        assertEquals(0.0, pressure(A), 1e-9);
        assertEquals(0, status(A).lifeSupportDemandWatts());
    }

    @Test
    @DisplayName("a unit standing in a cell that belongs to no compartment serves nothing")
    void lifeSupportOutsideAnyCompartmentIsIgnored() {
        publishOneEmptyRoom();
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(new BlockCell(500, 500, 500));
        for (int i = 0; i < 200; i++) {
            solve();
        }
        assertEquals(0.0, pressure(A), 1e-9);
        assertEquals(0, status(A).lifeSupportUnits());
    }

    @Test
    @DisplayName("a breach outruns one unit: capacity is a rate, so the machine cannot win")
    void lifeSupportCannotOutrunALargeBreach() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .breachedRoom(A, 8, cell(0), cell(1))
                .vent(ConnectionKind.BREACH, 64, A)
                .build());
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(cell(0));
        for (int i = 0; i < 10_000; i++) {
            solve();
        }
        assertTrue(pressure(A) < 0.5 * TUNING.nominalPressurePascals(),
                "a hull opening beats one life-support unit, got " + pressure(A));
        assertEquals(TUNING.lifeSupportWatts(), status(A).lifeSupportServedWatts(),
                "and it is running flat out while losing");
    }

    // ---------------------------------------------------------------- topology reconciliation

    @Test
    @DisplayName("a merge sums the gas of both rooms rather than picking one")
    void mergeSumsBothRooms() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        double before = totalMoles();

        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, 32, cell(0), cell(1), cell(10), cell(11))
                .build());
        solve();
        assertEquals(before, totalMoles(), 1e-9);
        assertEquals(1, atmosphere.statuses(SHIP).size());
    }

    @Test
    @DisplayName("a split divides the gas by volume rather than giving it all to the survivor")
    void splitDividesByVolume() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 40, cell(0), cell(1), cell(10), cell(11))
                .build());
        solve();
        double before = totalMoles();

        // The wall goes up: A keeps its anchor and ten cells, C takes the other thirty.
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, 10, cell(0), cell(1))
                .room(C, 30, cell(10), cell(11))
                .link(ConnectionKind.DOOR, false, 1, A, C)
                .build());
        solve();
        assertEquals(before, totalMoles(), 1e-9, "a wall creates and destroys no gas");
        assertEquals(0.25 * before, moles(A), 1e-9, "a quarter of the volume keeps a quarter");
        assertEquals(0.75 * before, moles(C), 1e-9);
        assertEquals(pressure(A), pressure(C), 1e-6, "splitting a room leaves both at one pressure");
    }

    /**
     * The topology of one version can be published twice: by the job that rebuilt it, and then by the engine that
     * was still catching up, which may have numbered a room the job had not seen differently.
     */
    @Test
    @DisplayName("rooms that are numbered afresh at the same version keep their own air")
    void roomsNumberedAfreshAtTheSameVersionKeepTheirAir() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 4, cell(0), cell(1))
                .room(B, 40, cell(10), cell(11))
                .link(ConnectionKind.DOOR, false, 1, A, B)
                .build());
        solve();
        double small = moles(A);
        double large = moles(B);

        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(B, 4, cell(0), cell(1))
                .room(C, 40, cell(10), cell(11))
                .link(ConnectionKind.DOOR, false, 1, B, C)
                .build());
        AtmosphereShipView view = solve();
        assertEquals(small, moles(B), 1e-9, "the small room's air stayed in it");
        assertEquals(large, moles(C), 1e-9, "and the large room's in it");
        assertEquals(0.0, view.vacuumLossMoles(), 1e-12);
    }

    @Test
    @DisplayName("a room that ceases to exist has its gas vented rather than silently dropped")
    void deletedCompartmentsVentTheirGas() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        double roomB = moles(B);
        assertTrue(roomB > 0.0);

        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, 8, cell(0), cell(1))
                .build());
        AtmosphereShipView view = solve();
        assertEquals(roomB, view.vacuumLossMoles(), 1e-9,
                "the deconstructed room's air went to space, and the ledger says so");
    }

    @Test
    @DisplayName("newly enclosed space starts as the vacuum it was, not as free air")
    void newCompartmentsStartEvacuated() {
        publishOneEmptyRoom();
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(cell(0));
        for (int i = 0; i < 2_000; i++) {
            solve();
        }
        double filled = moles(A);
        assertTrue(filled > 0.0);

        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, 8, cell(0), cell(1))
                .room(C, 8, cell(30), cell(31))
                .link(ConnectionKind.DOOR, false, 1, A, C)
                .build());
        solve();
        assertEquals(0.0, moles(C), 1e-12,
                "building a room in space does not conjure an atmosphere into it");
        assertEquals(filled, moles(A), 1e-9);
    }

    @Test
    @DisplayName("a ship held while she is built gets air in every room she has when she arrives")
    void anArrivingShipIsSeededWhole() {
        // Issue #279: a streamed hull whose topology was clean with half her rooms enclosed was
        // reconciled then, and every room closed after it was vacuum behind an interlocked door.
        atmosphere.holdArrival(SHIP);
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 8, cell(0), cell(1))
                .build());
        AtmosphereShipView held = solve();
        assertEquals(AtmosphereDegradeReason.ARRIVING, held.degrade());
        assertFalse(atmosphere.reconciled(SHIP), "nothing is reconciled while she is arriving");
        assertEquals(0.0, moles(A), 0.0);

        publishTwoRooms(ConnectionKind.DOOR, false, 2L);
        assertEquals(AtmosphereDegradeReason.ARRIVING, solve().degrade());
        atmosphere.arrived(SHIP);
        assertFalse(atmosphere.arriving(SHIP));
        assertTrue(solve().solvable());
        assertEquals(TUNING.nominalPressurePascals(), pressure(A), 1e-6);
        assertEquals(TUNING.nominalPressurePascals(), pressure(B), 1e-6,
                "the room enclosed last has air too");
    }

    @Test
    @DisplayName("a ship reconciled empty before her hold is still seeded whole when she arrives")
    void anArrivalAfterAnEmptyReconcileSeeds() {
        // Her plate reconciled with no rooms at all before the stream began: that is not an arrival.
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L).build());
        assertTrue(solve().solvable());
        assertTrue(atmosphere.reconciled(SHIP));
        atmosphere.holdArrival(SHIP);
        publishTwoRooms(ConnectionKind.DOOR, false, 2L);
        solve();
        atmosphere.arrived(SHIP);
        solve();
        assertEquals(TUNING.nominalPressurePascals(), pressure(A), 1e-6);
        assertEquals(TUNING.nominalPressurePascals(), pressure(B), 1e-6);
    }

    @Test
    @DisplayName("an arrival never refills a ship that already holds gas, and a second release is nothing")
    void anArrivalDoesNotRefillAShipWithGas() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        double before = totalMoles();
        assertTrue(before > 0.0);
        atmosphere.holdArrival(SHIP);
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, 8, cell(0), cell(1))
                .room(B, 24, cell(10), cell(11))
                .room(C, 8, cell(30), cell(31))
                .link(ConnectionKind.DOOR, false, 4, A, B)
                .build());
        solve();
        atmosphere.arrived(SHIP);
        atmosphere.arrived(SHIP);
        solve();
        assertEquals(before, totalMoles(), 1e-9, "the gas she had is the gas she has");
        assertEquals(0.0, moles(C), 1e-12, "a room she gained holding gas is new space, and vacuum");
    }

    @Test
    @DisplayName("retiring a held ship drops the hold")
    void retiringDropsTheHold() {
        atmosphere.holdArrival(SHIP);
        atmosphere.onLifecycleTransition(retireTransition());
        assertFalse(atmosphere.arriving(SHIP));
    }

    @Test
    @DisplayName("reconciliation happens before flow, so no gas crosses a stale graph")
    void reconciliationPrecedesFlow() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        double before = totalMoles();
        // Same tick: the wall between them comes down and the rooms merge, with a vacuum-side
        // breach on the survivor. If flow ran against the old graph first it would move gas
        // between compartments that no longer exist.
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .breachedRoom(A, 32, cell(0), cell(1), cell(10), cell(11))
                .vent(ConnectionKind.BREACH, 1, A)
                .build());
        AtmosphereShipView view = solve();
        assertEquals(
                before,
                totalMoles() + view.vacuumLossMoles(),
                1e-9,
                "every mole is in the merged room or on the ledger");
        assertEquals(1, atmosphere.statuses(SHIP).size());
    }

    // ---------------------------------------------------------------- degradation and sleeping

    @Test
    @DisplayName("a dirty view degrades by name and does not touch gas")
    void dirtyViewDegrades() {
        publishTwoRooms(ConnectionKind.DOOR, true);
        solve();
        double before = totalMoles();

        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, 8, cell(0), cell(1))
                .room(B, 24, cell(10), cell(11))
                .link(ConnectionKind.DOOR, true, 4, A, B)
                .dirty()
                .build());
        AtmosphereShipView view = solve();
        assertEquals(AtmosphereDegradeReason.TOPOLOGY_DIRTY, view.degrade());
        assertFalse(view.solvable());
        assertEquals(before, totalMoles(), 1e-12, "a degraded tick moves nothing");
    }

    @Test
    @DisplayName("an ownership-invalid view degrades by its own name")
    void ownershipInvalidDegrades() {
        publishTwoRooms(ConnectionKind.DOOR, true);
        solve();
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, 8, cell(0), cell(1))
                .ownershipInvalid()
                .build());
        assertEquals(AtmosphereDegradeReason.OWNERSHIP_INVALID, solve().degrade());
    }

    @Test
    @DisplayName("a ship with no published topology degrades rather than inventing one")
    void missingTopologyDegrades() {
        assertEquals(AtmosphereDegradeReason.NO_TOPOLOGY, solve().degrade());
    }

    @Test
    @DisplayName("an equilibrated ship costs no active connections and publishes no change")
    void equilibratedShipsSleep() {
        publishTwoRooms(ConnectionKind.DOOR, true);
        for (int i = 0; i < 8_000; i++) {
            solve();
        }
        AtmosphereShipView settled = solve();
        assertEquals(0, settled.activeConnections(), "an equalized door is asleep");
        assertTrue(settled.quiet(), "and produces no payload for an observer");
        assertEquals(0, settled.activeCompartments());
    }

    @Test
    @DisplayName("a room that has finished venting lets its breach sleep like any other connection")
    void fullyVentedBreachesSleep() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .breachedRoom(A, 6, cell(0), cell(1))
                .vent(ConnectionKind.BREACH, 4, A)
                .build());
        for (int i = 0; i < 40_000; i++) {
            solve();
        }

        AtmosphereShipView settled = solve();
        assertEquals(0, settled.activeConnections(),
                "a room at space pressure is equilibrated with space");
        assertEquals(0, settled.activeCompartments(),
                "so it costs nothing per tick, exactly like a sealed room does");
        assertTrue(pressure(A) <= TUNING.equilibriumPressurePascals());
    }

    @Test
    @DisplayName("an aperture change elsewhere does not freeze an equalization already in flight")
    void unrelatedRepublicationDoesNotFreezeFlow() {
        publishTwoPairs(1L, 1);
        solve();
        atmosphere.install(SHIP, List.of(
                new CompartmentGasRecord(cell(0), 8, TUNING.nominalAtmosphere(8)),
                new CompartmentGasRecord(cell(10), 24, CompartmentAtmosphere.VACUUM),
                new CompartmentGasRecord(cell(20), 8, TUNING.nominalAtmosphere(8)),
                new CompartmentGasRecord(cell(30), 8, TUNING.nominalAtmosphere(8))));
        publishTwoPairs(2L, 1);
        for (int i = 0; i < 5; i++) {
            solve();
        }
        assertTrue(pressure(A) - pressure(B) > 1_000.0, "the door is mid-equalization");

        // A door on the far side of the ship changes area, over and over. Same rooms, same gas,
        // same A-B door. An earlier revision replaced the awake set on every republication and put
        // this equalization to sleep, leaving the two rooms permanently unequal.
        for (int round = 0; round < 40; round++) {
            publishTwoPairs(3L + round, 1 + (round % 3));
            for (int i = 0; i < 50; i++) {
                solve();
            }
        }

        assertEquals(pressure(A), pressure(B), 1.0,
                "the door kept equalizing across forty unrelated republications");
    }

    @Test
    @DisplayName("a room deconstructed to space vents, whatever else was built that tick")
    void deletedCompartmentsVentEvenWhenNewRoomsAppear() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        double roomB = moles(B);
        assertTrue(roomB > 0.0);

        // B is deconstructed to space and, in the same version bump, an unrelated sealed room is
        // built fifty cells away. An earlier revision shared every unplaceable parcel across the
        // compartments no parcel claimed, which teleported B's air into C — conserving moles, and
        // therefore invisible to a conservation assertion.
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, 8, cell(0), cell(1))
                .room(C, 8, cell(50), cell(51))
                .build());
        AtmosphereShipView view = solve();

        assertEquals(roomB, view.vacuumLossMoles(), 1e-9, "the deconstructed room's air went out");
        assertEquals(0.0, moles(C), 1e-12,
                "and did not reappear in a sealed room built the same tick");
    }

    @Test
    @DisplayName("a settled ship wakes when a breach opens, without anyone polling it")
    void breachWakesASettledShip() {
        publishTwoRooms(ConnectionKind.DOOR, true);
        for (int i = 0; i < 8_000; i++) {
            solve();
        }
        assertEquals(0, solve().activeConnections());

        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .breachedRoom(A, 8, cell(0), cell(1))
                .room(B, 24, cell(10), cell(11))
                .link(ConnectionKind.DOOR, true, 4, A, B)
                .vent(ConnectionKind.BREACH, 2, A)
                .build());
        AtmosphereShipView view = solve();
        assertNotEquals(0, view.activeConnections(), "a hull opening wakes the ship");
        assertTrue(view.vacuumLossMoles() > 0.0);
    }

    // ---------------------------------------------------------------- persistence surface

    @Test
    @DisplayName("stored gas rebinds by anchor cell after the ids are rebuilt from scratch")
    void gasRebindsByAnchorAcrossFreshIds() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        List<CompartmentGasRecord> saved = atmosphere.gasRecords(SHIP);
        assertEquals(2, saved.size());

        // A reload: same rooms, same anchors, brand new compartment ids.
        CompartmentAtmosphereSystem reloaded = new CompartmentAtmosphereSystem(
                topology, registry, allocation, TUNING, Optional.empty());
        reloaded.onLifecycleTransition(activateTransition());
        reloaded.install(SHIP, saved);
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 7L)
                .room(new CompartmentId(90L), 8, cell(0), cell(1))
                .room(new CompartmentId(91L), 24, cell(10), cell(11))
                .link(ConnectionKind.DOOR, false, 4,
                        new CompartmentId(90L), new CompartmentId(91L))
                .build());
        reloaded.solve(handle, stamp());

        assertEquals(
                TUNING.nominalMolesPerCell() * 8,
                reloaded.statuses(SHIP).get(new CompartmentId(90L)).pressurePascals()
                        * 8 / TUNING.molarPressurePerCubicMetre(),
                1e-6);
        assertEquals(2, reloaded.gasRecords(SHIP).size());
    }

    @Test
    @DisplayName("a rediscovery after a load keeps the staged gas instead of discarding it")
    void rediscoveryDoesNotDiscardStagedGas() {
        // The order a real server can produce: P10 of one session wrote the file, the next session
        // reads it and stages the records in P2, and a lifecycle transition for the same ship
        // arrives in P0 of a later tick before the first solve has rebound anything.
        atmosphere.install(SHIP, List.of(
                new CompartmentGasRecord(cell(0), 8, TUNING.nominalAtmosphere(8)),
                new CompartmentGasRecord(cell(10), 24, CompartmentAtmosphere.VACUUM)));
        rediscover();
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();

        assertEquals(TUNING.nominalPressurePascals(), pressure(A), 1e-6,
                "the staged room came back full");
        assertEquals(0.0, pressure(B), 1e-9,
                "and the staged empty room came back empty rather than seeded at nominal");
    }

    @Test
    @DisplayName("a ship is persist-dirty only after its gas actually moves")
    void persistenceTracksRealChange() {
        publishTwoRooms(ConnectionKind.DOOR, true);
        solve();
        assertTrue(atmosphere.dirtyShips().contains(SHIP), "seeding a ship is a change");
        atmosphere.markClean(SHIP);
        for (int i = 0; i < 8_000; i++) {
            solve();
        }
        atmosphere.markClean(SHIP);
        solve();
        assertFalse(atmosphere.dirtyShips().contains(SHIP),
                "an equilibrated ship rewrites nothing to disk");
    }

    @Test
    @DisplayName("a retired ship is reported once so its file can be deleted")
    void retirementIsReported() {
        publishTwoRooms(ConnectionKind.DOOR, false);
        solve();
        atmosphere.onLifecycleTransition(retireTransition());
        assertTrue(atmosphere.retired().contains(SHIP));
        atmosphere.acknowledgeRetired(atmosphere.retired());
        assertFalse(atmosphere.retired().contains(SHIP));
        assertEquals(AtmosphereDegradeReason.SHIP_NOT_LIVE, solve().degrade());
    }

    // ---------------------------------------------------------------- helpers

    private AtmosphereShipView solve() {
        TickStamp stamp = stamp();
        // P4 first: the power graph has to publish before P5 can allocate over it, which is the
        // whole of "life support runs on real delivered watts" rather than on a declared number.
        powerTopology.pumpTopology();
        atmosphere.declareDemand(handle, stamp);
        allocation.solve(handle, stamp);
        return atmosphere.solve(handle, stamp).orElseThrow();
    }

    private TickStamp stamp() {
        return new TickStamp(++tick);
    }

    private ShipLifecycleTransition activateTransition() {
        ShipHandle discovered = new ShipHandle(SHIP, ShipEpoch.INITIAL.next());
        return new ShipLifecycleTransition(
                discovered, handle, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
    }

    /**
     * The ship drops out of the loaded set and is seen again under a fresh incarnation: the only
     * legal route back to DISCOVERED that ADR-0002 D4 declares from ACTIVE.
     */
    private void rediscover() {
        ShipHandle missing = new ShipHandle(SHIP, handle.epoch().next());
        atmosphere.onLifecycleTransition(new ShipLifecycleTransition(
                handle, missing, ShipLifecycleState.ACTIVE, ShipLifecycleState.MISSING,
                LifecycleReason.ABSENT_FROM_LOADED_SET, stamp()));
        ShipHandle rediscovered = new ShipHandle(SHIP, missing.epoch().next());
        atmosphere.onLifecycleTransition(new ShipLifecycleTransition(
                missing, rediscovered, ShipLifecycleState.MISSING, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        handle = rediscovered;
    }

    private ShipLifecycleTransition retireTransition() {
        return new ShipLifecycleTransition(
                handle,
                new ShipHandle(SHIP, handle.epoch().next()),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.RETIRED,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                stamp());
    }

    private void publishOneEmptyRoom() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 8, cell(0), cell(1))
                .build());
        atmosphere.install(SHIP, List.of(
                new CompartmentGasRecord(cell(0), 8, CompartmentAtmosphere.VACUUM)));
    }

    /**
     * Two independent pairs: A-B behind an open door, and C-D behind a door of the given area.
     *
     * <p>Deliberately disconnected. A far door that shares a room with the pair under test would
     * re-wake that pair through the touched set every tick and the test would pass whether or not
     * reconcile retains its awake connections ΓÇö which is exactly the trap an independent reviewer
     * warned about after my first attempt at this fixture fell into it.
     */
    private void publishTwoPairs(long version, int farArea) {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, version)
                .room(A, 8, cell(0), cell(1))
                .room(B, 24, cell(10), cell(11))
                .room(C, 8, cell(20), cell(21))
                .room(D, 8, cell(30), cell(31))
                .link(ConnectionKind.DOOR, true, 4, A, B)
                .link(ConnectionKind.DOOR, true, farArea, C, D)
                .build());
    }

    private void publishTwoRooms(ConnectionKind kind, boolean open) {
        publishTwoRooms(kind, open, 1L);
    }

    private void publishTwoRooms(ConnectionKind kind, boolean open, long version) {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, version)
                .room(A, 8, cell(0), cell(1))
                .room(B, 24, cell(10), cell(11))
                .link(kind, open, 4, A, B)
                .build());
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }

    private CompartmentAtmosphereStatus status(CompartmentId id) {
        return atmosphere.statuses(SHIP).get(id);
    }

    private double pressure(CompartmentId id) {
        CompartmentAtmosphereStatus status = status(id);
        return status == null ? 0.0 : status.pressurePascals();
    }

    private double moles(CompartmentId id) {
        return atmosphere.gas(SHIP, id).map(CompartmentAtmosphere::totalMoles).orElse(0.0);
    }

    private double totalMoles() {
        double total = 0.0;
        for (CompartmentId id : atmosphere.statuses(SHIP).keySet()) {
            total += moles(id);
        }
        return total;
    }

    private ComponentRecord registerPower(ComponentTypeId type, BlockCell cell, int declared) {
        return registry.register(
                SHIP,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 16, true)),
                ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerLifeSupport(BlockCell cell) {
        return registry.register(
                SHIP,
                AtmosphereTypes.LIFE_SUPPORT,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(LifeSupportExtension.ENABLED),
                ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
    }

    private void destroy(ComponentRecord record) {
        ComponentRecord live = registry.get(record.key(), SHIP).orElseThrow();
        registry.update(
                live.key(), SHIP, live.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, live.extension(),
                ComponentCause.EXPLICIT_MUTATION, stamp());
    }
}
