package dev.voidcraft.domain.station;

import static dev.voidcraft.domain.station.StationTestSupport.BRIDGE;
import static dev.voidcraft.domain.station.StationTestSupport.ENGINE_ROOM;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Sessions and control leases: contention, transfer, takeover, timeout, death, unload,
 * disconnect, reconnect, stale sessions, and physical context.
 */
class StationProtocolTest {

    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey RIVAL = new ActorKey(8);
    private static final ActorKey CAPTAIN = new ActorKey(9);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final SessionKey RIVAL_SESSION = new SessionKey(200, 1);
    private static final SessionKey CAPTAIN_SESSION = new SessionKey(300, 1);

    private final StationRegistry registry = new StationRegistry();
    private final StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
    private final StationPolicy policy = StationPolicy.standard();
    private StationProtocol protocol;
    private StationDescriptor helmStation;
    private StationDescriptor engineering;
    private StationDescriptor captainChair;
    private TickStamp tick = new TickStamp(500);

    @BeforeEach
    void setUp() {
        protocol = new StationProtocol(registry, policy, StationPermissions.standard(), crew);
        protocol.observe(SHIP);
        helmStation = registry.bind(
                SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        captainChair = registry.bind(
                SHIP_KEY, StationRoles.CAPTAIN, new BlockCell(1, 0, 0), ControlSharing.EXCLUSIVE, tick);
        engineering = registry.bind(
                SHIP_KEY, StationRoles.ENGINEERING, ENGINE_ROOM, ControlSharing.SHARED, tick);
        crew.place(PILOT, BRIDGE);
        crew.place(RIVAL, BRIDGE);
        crew.place(CAPTAIN, BRIDGE);
    }

    @Nested
    @DisplayName("physical binding")
    class Binding {

        @Test
        @DisplayName("stations are indexed by ship, cell, and role without any layout knowledge")
        void indexed() {
            assertEquals(3, registry.stationsOf(SHIP_KEY).size());
            assertEquals(helmStation, registry.at(SHIP_KEY, BRIDGE).orElseThrow());
            assertEquals(
                    java.util.List.of(engineering),
                    registry.stationsOf(SHIP_KEY, StationRoles.ENGINEERING));
        }

        @Test
        @DisplayName("a role this module never heard of binds and seats exactly like a built-in")
        void extensibleRole() {
            StationRole cargo = StationRole.parse("shipyard:cargo_master");
            StationDescriptor station = registry.bind(
                    SHIP_KEY, cargo, new BlockCell(5, 0, 0), ControlSharing.EXCLUSIVE, tick);
            crew.place(PILOT, new BlockCell(5, 0, 0));
            StationSession session = open(PILOT_SESSION, PILOT, station).orElseThrow();
            assertEquals(cargo, session.role());
        }

        @Test
        @DisplayName("unbinding a console ends the lease taken at it and closes the seat")
        void unbindEndsLease() {
            open(PILOT_SESSION, PILOT, helmStation);
            assertTrue(protocol.acquire(PILOT_SESSION, tick).isAvailable());
            registry.unbind(helmStation.id(), tick);
            assertEquals(0, protocol.leaseCount());
            assertTrue(protocol.session(PILOT_SESSION).isEmpty());
        }
    }

    @Nested
    @DisplayName("two-client contention")
    class Contention {

        @Test
        @DisplayName("an exclusive station denies a second acquire rather than silently switching")
        void exclusiveDenies() {
            open(PILOT_SESSION, PILOT, helmStation);
            open(RIVAL_SESSION, RIVAL, helmStation);
            ControlLease held = protocol.acquire(PILOT_SESSION, tick).orElseThrow();
            StationResult<ControlLease> denied = protocol.acquire(RIVAL_SESSION, tick);
            assertEquals(
                    StationFaultCode.NO_CONTROL_LEASE, denied.fault().orElseThrow().code());
            assertEquals(held, protocol.leaseOf(PILOT_SESSION).orElseThrow());
            assertEquals(1, protocol.leaseCount());
        }

        @Test
        @DisplayName("a shared station admits both operators concurrently")
        void sharedAdmitsBoth() {
            crew.place(PILOT, ENGINE_ROOM);
            crew.place(RIVAL, ENGINE_ROOM);
            open(PILOT_SESSION, PILOT, engineering);
            open(RIVAL_SESSION, RIVAL, engineering);
            assertTrue(protocol.acquire(PILOT_SESSION, tick).isAvailable());
            assertTrue(protocol.acquire(RIVAL_SESSION, tick).isAvailable());
            assertEquals(2, protocol.leasesAt(engineering.id()).size());
        }

        @Test
        @DisplayName("re-acquiring renews rather than minting a second lease")
        void reacquireRenews() {
            open(PILOT_SESSION, PILOT, helmStation);
            ControlLease first = protocol.acquire(PILOT_SESSION, tick).orElseThrow();
            tick = new TickStamp(tick.tick() + 10);
            ControlLease again = protocol.acquire(PILOT_SESSION, tick).orElseThrow();
            assertEquals(first.id(), again.id());
            assertTrue(again.expiresTick() > first.expiresTick());
            assertEquals(1, protocol.leaseCount());
        }

        @Test
        @DisplayName("sitting at a second console is not entitlement to take the first")
        void takeoverNeedsEntitlement() {
            open(PILOT_SESSION, PILOT, helmStation);
            open(RIVAL_SESSION, RIVAL, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            assertEquals(
                    StationFaultCode.NO_PERMISSION,
                    protocol.takeOver(RIVAL_SESSION, tick).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an actor seated in the captain's chair may take the helm from its holder")
        void captainTakesOver() {
            open(PILOT_SESSION, PILOT, helmStation);
            open(CAPTAIN_SESSION, CAPTAIN, captainChair);
            SessionKey captainAtHelm = new SessionKey(301, 1);
            open(captainAtHelm, CAPTAIN, helmStation);
            ControlLease pilots = protocol.acquire(PILOT_SESSION, tick).orElseThrow();
            ControlLease taken = protocol.takeOver(captainAtHelm, tick).orElseThrow();
            assertNotEquals(pilots.id(), taken.id());
            assertTrue(protocol.leaseOf(PILOT_SESSION).isEmpty());
            assertEquals(1, protocol.leasesAt(helmStation.id()).size());
        }

        @Test
        @DisplayName("a transfer hands the station to a named successor at the same seat")
        void transferToSuccessor() {
            open(PILOT_SESSION, PILOT, helmStation);
            open(RIVAL_SESSION, RIVAL, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            ControlLease handed = protocol.transfer(PILOT_SESSION, RIVAL_SESSION, tick).orElseThrow();
            assertEquals(RIVAL_SESSION, handed.holder());
            assertTrue(protocol.leaseOf(PILOT_SESSION).isEmpty());
        }

        @Test
        @DisplayName("a transfer the successor cannot complete leaves the incumbent holding")
        void failedTransferDoesNotStripTheIncumbent() {
            open(PILOT_SESSION, PILOT, helmStation);
            open(RIVAL_SESSION, RIVAL, helmStation);
            ControlLease held = protocol.acquire(PILOT_SESSION, tick).orElseThrow();
            // The successor walks away between being named and the handover running. Ending the
            // incumbent's lease first would leave a ship in flight with nobody at the helm.
            crew.remove(RIVAL);
            assertEquals(
                    StationFaultCode.WRONG_CONTEXT,
                    protocol.transfer(PILOT_SESSION, RIVAL_SESSION, tick)
                            .fault().orElseThrow().code());
            assertEquals(held, protocol.leaseOf(PILOT_SESSION).orElseThrow());
            assertEquals(1, protocol.leaseCount());
        }

        @Test
        @DisplayName("a transfer from a session that holds nothing is refused")
        void transferNeedsALease() {
            open(PILOT_SESSION, PILOT, helmStation);
            open(RIVAL_SESSION, RIVAL, helmStation);
            assertEquals(
                    StationFaultCode.NO_CONTROL_LEASE,
                    protocol.transfer(PILOT_SESSION, RIVAL_SESSION, tick)
                            .fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("session lifecycle")
    class Lifecycle {

        @Test
        @DisplayName("a reconnect mints a new incarnation and revokes the old one's lease")
        void reconnectRevokesPredecessor() {
            open(PILOT_SESSION, PILOT, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            SessionKey reconnected = PILOT_SESSION.reconnected();
            assertTrue(open(reconnected, PILOT, helmStation).isAvailable());
            assertTrue(protocol.session(PILOT_SESSION).isEmpty());
            assertEquals(0, protocol.leaseCount());
            assertTrue(protocol.acquire(reconnected, tick).isAvailable());
        }

        @Test
        @DisplayName("an older incarnation cannot reopen behind a live one")
        void staleIncarnationRefused() {
            SessionKey later = new SessionKey(100, 4);
            open(later, PILOT, helmStation);
            assertEquals(
                    StationFaultCode.REPLAY_OR_SEQUENCE,
                    open(PILOT_SESSION, PILOT, helmStation).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("closing one of an actor's two sessions leaves the other's lease alone")
        void closingOneSessionKeepsTheOther() {
            crew.place(PILOT, BRIDGE);
            open(PILOT_SESSION, PILOT, helmStation);
            SessionKey second = new SessionKey(101, 1);
            crew.place(PILOT, BRIDGE);
            open(second, PILOT, captainChair);
            protocol.acquire(PILOT_SESSION, tick);
            protocol.acquire(second, tick);
            assertEquals(2, protocol.leaseCount());
            protocol.closeSession(second, tick);
            assertEquals(1, protocol.leaseCount());
            assertTrue(protocol.leaseOf(PILOT_SESSION).isPresent());
        }

        @Test
        @DisplayName("disconnecting an actor closes every session they hold")
        void disconnectClosesAll() {
            open(PILOT_SESSION, PILOT, helmStation);
            SessionKey second = new SessionKey(101, 1);
            open(second, PILOT, captainChair);
            protocol.acquire(PILOT_SESSION, tick);
            protocol.acquire(second, tick);
            assertEquals(2, protocol.disconnect(PILOT, tick));
            assertEquals(0, protocol.leaseCount());
            assertEquals(0, protocol.sessionCount());
        }

        @Test
        @DisplayName("death releases the stick and remembers the seat; resume restores it")
        void deathSuspendsAndResumeRestores() {
            open(PILOT_SESSION, PILOT, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            assertEquals(1, protocol.suspendForDeath(PILOT, tick));
            assertEquals(0, protocol.leaseCount());
            assertEquals(
                    SessionState.SUSPENDED, protocol.session(PILOT_SESSION).orElseThrow().state());
            assertEquals(
                    StationFaultCode.NOT_AUTHENTICATED,
                    protocol.acquire(PILOT_SESSION, tick).fault().orElseThrow().code());
            assertTrue(protocol.resume(PILOT_SESSION, tick).isAvailable());
            assertTrue(protocol.acquire(PILOT_SESSION, tick).isAvailable());
        }

        @Test
        @DisplayName("a lapsed lease expires before its session does")
        void leaseTimesOutBeforeSession() {
            open(PILOT_SESSION, PILOT, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            TickStamp afterLease = new TickStamp(tick.tick() + policy.leaseTimeoutTicks());
            assertEquals(1, protocol.expire(afterLease));
            assertEquals(0, protocol.leaseCount());
            assertEquals(1, protocol.sessionCount());
            TickStamp afterSession = new TickStamp(tick.tick() + policy.sessionTimeoutTicks());
            assertEquals(1, protocol.expire(afterSession));
            assertEquals(0, protocol.sessionCount());
        }

        @Test
        @DisplayName("activity renews the lease so a working operator is never timed out")
        void activityRenews() {
            open(PILOT_SESSION, PILOT, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            for (int step = 1; step <= 5; step++) {
                TickStamp later = new TickStamp(tick.tick() + step * (policy.leaseTimeoutTicks() - 1));
                protocol.touch(PILOT_SESSION, later);
                assertEquals(0, protocol.expire(later));
            }
            assertEquals(1, protocol.leaseCount());
        }

        @Test
        @DisplayName("a lifecycle fence releases the stick and suspends the crew")
        void fenceReleasesAndSuspends() {
            open(PILOT_SESSION, PILOT, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            ShipHandle successor = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());
            protocol.onLifecycleTransition(new ShipLifecycleTransition(
                    SHIP, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                    LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
            assertEquals(0, protocol.leaseCount());
            assertEquals(
                    SessionState.SUSPENDED, protocol.session(PILOT_SESSION).orElseThrow().state());
            assertEquals(
                    StationFaultCode.LIFECYCLE_BUSY,
                    protocol.resume(PILOT_SESSION, tick).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("retirement removes every session and station the ship had")
        void retirementClearsEverything() {
            open(PILOT_SESSION, PILOT, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            ShipHandle quiescing = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());
            protocol.onLifecycleTransition(new ShipLifecycleTransition(
                    SHIP, quiescing, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                    LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
            ShipHandle suspended = new ShipHandle(SHIP_KEY, quiescing.epoch().next());
            protocol.onLifecycleTransition(new ShipLifecycleTransition(
                    quiescing, suspended, ShipLifecycleState.QUIESCING, ShipLifecycleState.SUSPENDED,
                    LifecycleReason.PERSISTENCE_ACKNOWLEDGED, tick));
            ShipHandle retired = new ShipHandle(SHIP_KEY, suspended.epoch().next());
            protocol.onLifecycleTransition(new ShipLifecycleTransition(
                    suspended, retired, ShipLifecycleState.SUSPENDED, ShipLifecycleState.RETIRED,
                    LifecycleReason.RETENTION_WINDOW_EXPIRED, tick));
            assertEquals(0, protocol.sessionCount());
            assertEquals(0, protocol.leaseCount());
            assertEquals(0, registry.stationsOf(SHIP_KEY).size());
        }
    }

    @Nested
    @DisplayName("station context")
    class Context {

        @Test
        @DisplayName("an operator outside the console's radius cannot seat or hold it")
        void proximityRequired() {
            crew.place(PILOT, new BlockCell(40, 0, 0));
            assertEquals(
                    StationFaultCode.WRONG_CONTEXT,
                    open(PILOT_SESSION, PILOT, helmStation).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("walking away from a held console fails the context check")
        void walkingAwayLosesContext() {
            open(PILOT_SESSION, PILOT, helmStation);
            protocol.acquire(PILOT_SESSION, tick);
            crew.remove(PILOT);
            assertEquals(
                    StationFaultCode.WRONG_CONTEXT,
                    protocol.requireContext(PILOT_SESSION).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("remote access is refused unless server policy names the role")
        void remoteIsPolicyGated() {
            crew.remove(PILOT);
            assertEquals(
                    StationFaultCode.WRONG_CONTEXT,
                    protocol.openSession(
                                    PILOT_SESSION, PILOT, SHIP, helmStation.id(),
                                    StationAccessMode.REMOTE, tick)
                            .fault().orElseThrow().code());
            StationRegistry remoteRegistry = new StationRegistry();
            StationProtocol permissive = new StationProtocol(
                    remoteRegistry,
                    policy.withRemoteRoles(Set.of(StationRoles.HELM)),
                    StationPermissions.standard(),
                    crew);
            permissive.observe(SHIP);
            StationDescriptor remoteHelm = remoteRegistry.bind(
                    SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
            assertTrue(permissive.openSession(
                            PILOT_SESSION, PILOT, SHIP, remoteHelm.id(),
                            StationAccessMode.REMOTE, tick)
                    .isAvailable());
        }

        @Test
        @DisplayName("a server-origin seat waives the proximity query and nothing else (Issue #107)")
        void serverSeatWaivesOnlyProximity() {
            // No body anywhere: the proximity port has never heard of this actor.
            crew.remove(PILOT);
            assertTrue(protocol.openSession(
                            PILOT_SESSION, PILOT, SHIP, helmStation.id(), StationAccessMode.SERVER, tick)
                    .isAvailable(),
                    "there is nothing to measure, so the seat opens");
            assertTrue(protocol.requireContext(PILOT_SESSION).isAvailable(),
                    "and stage 7 stays satisfied for as long as the seat is open");
            assertTrue(protocol.acquire(PILOT_SESSION, tick).isAvailable());

            // The lease is still exclusive: a second server seat at the same console is refused.
            SessionKey second = new SessionKey(PILOT_SESSION.session() + 1_000L, 1L);
            assertTrue(protocol.openSession(
                            second, RIVAL, SHIP, helmStation.id(), StationAccessMode.SERVER, tick)
                    .isAvailable());
            assertEquals(StationFaultCode.NO_CONTROL_LEASE,
                    protocol.acquire(second, tick).fault().orElseThrow().code(),
                    "a server seat does not take a lease somebody else holds");
            // The waiver is the context check only: close the seat and stage 7 refuses it like any
            // other, because the session, not the access mode, is what it asks about.
            protocol.closeSession(PILOT_SESSION, tick);
            assertEquals(StationFaultCode.NOT_AUTHENTICATED,
                    protocol.requireContext(PILOT_SESSION).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("the crew admission bound is checked before a session is allocated")
        void crewBoundIsAdmissionControl() {
            StationPolicy tiny = new StationPolicy(100, 300, 8, 8, 16, 4, 1, Set.of());
            StationRegistry small = new StationRegistry();
            StationProtocol bounded =
                    new StationProtocol(small, tiny, StationPermissions.standard(), crew);
            bounded.observe(SHIP);
            StationDescriptor first = small.bind(
                    SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
            StationDescriptor second = small.bind(
                    SHIP_KEY, StationRoles.ENGINEERING, new BlockCell(1, 0, 0),
                    ControlSharing.SHARED, tick);
            assertTrue(bounded.openSession(
                            PILOT_SESSION, PILOT, SHIP, first.id(), StationAccessMode.PHYSICAL, tick)
                    .isAvailable());
            assertEquals(
                    StationFaultCode.RATE_LIMITED,
                    bounded.openSession(
                                    RIVAL_SESSION, RIVAL, SHIP, second.id(),
                                    StationAccessMode.PHYSICAL, tick)
                            .fault().orElseThrow().code());
            assertEquals(1, bounded.sessionCount());
        }
    }

    private StationResult<StationSession> open(
            SessionKey key, ActorKey actor, StationDescriptor station) {
        return protocol.openSession(
                key, actor, SHIP, station.id(), StationAccessMode.PHYSICAL, tick);
    }

    @Test
    @DisplayName("a closed session is stale: it can neither hold nor reacquire a lease")
    void staleSessionHoldsNothing() {
        open(PILOT_SESSION, PILOT, helmStation);
        protocol.acquire(PILOT_SESSION, tick);
        protocol.closeSession(PILOT_SESSION, tick);
        assertFalse(protocol.session(PILOT_SESSION).isPresent());
        assertEquals(
                StationFaultCode.NOT_AUTHENTICATED,
                protocol.acquire(PILOT_SESSION, tick).fault().orElseThrow().code());
        assertEquals(0, protocol.leaseCount());
    }
}
