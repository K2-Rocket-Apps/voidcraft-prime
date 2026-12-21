package dev.voidcraft.domain.station;

import static dev.voidcraft.domain.station.StationTestSupport.BRIDGE;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The lease-to-control-token binding under every end reason and every interleaving.
 *
 * <p>The bridge is deliberately driven <b>without</b> registering {@link HelmSystem} as a
 * lifecycle listener. Helm's own fence handler is a safety net, and a suite that let it run would
 * pass whether or not the bridge worked at all.
 */
class HelmLeaseBridgeTest {

    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey COPILOT = new ActorKey(8);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final SessionKey COPILOT_SESSION = new SessionKey(200, 1);
    private static final BlockCell SECOND_CONSOLE = new BlockCell(2, 0, 0);
    /** Helm learns a ship is live from a lifecycle transition, which must advance the epoch. */
    private static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());

    private final StationRegistry stations = new StationRegistry();
    private final StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
    private final StationPolicy policy = StationPolicy.standard();
    private HelmSystem helm;
    private HelmLeaseBridge bridge;
    private StationProtocol protocol;
    private StationDescriptor helmStation;
    private TickStamp tick = new TickStamp(500);

    @BeforeEach
    void setUp() {
        ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
        PropulsionSystem propulsion = new PropulsionSystem(registry);
        helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry));
        HelmCommands helmCommands = new HelmCommands(helm);
        helm.onLifecycleTransition(activation());
        protocol = new StationProtocol(stations, policy, StationPermissions.standard(), crew);
        protocol.observe(SHIP);
        bridge = new HelmLeaseBridge(helmCommands, StationRoles.HELM);
        protocol.addLeaseListener(bridge);
        helmStation = stations.bind(
                SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        crew.place(PILOT, BRIDGE);
        crew.place(COPILOT, BRIDGE);
    }

    @Nested
    @DisplayName("every end reason releases the stick")
    class EndReasons {

        @Test
        @DisplayName("a released lease revokes control")
        void released() {
            long lease = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            protocol.release(PILOT_SESSION, tick).orElseThrow();
            assertNoControl(lease);
        }

        @Test
        @DisplayName("a disconnect revokes control")
        void disconnected() {
            long lease = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            protocol.disconnect(PILOT, tick);
            assertNoControl(lease);
        }

        @Test
        @DisplayName("a lapsed lease revokes control")
        void timedOut() {
            long lease = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            protocol.expire(new TickStamp(tick.tick() + policy.leaseTimeoutTicks()));
            assertNoControl(lease);
        }

        @Test
        @DisplayName("an operator's death revokes control")
        void died() {
            long lease = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            protocol.suspendForDeath(PILOT, tick);
            assertNoControl(lease);
        }

        @Test
        @DisplayName("mining the console revokes control")
        void stationRemoved() {
            long lease = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            stations.unbind(helmStation.id(), tick);
            assertNoControl(lease);
        }

        @Test
        @DisplayName("a lifecycle fence revokes control through the bridge, not only through Helm")
        void fenced() {
            long lease = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            ShipHandle successor = new ShipHandle(SHIP_KEY, SHIP.epoch().next());
            protocol.onLifecycleTransition(new ShipLifecycleTransition(
                    SHIP, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                    LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
            // The handle advances after the fence releases, so the revoke reaches a Helm session
            // that still holds the pre-transition incarnation. Advancing first made this refusal
            // silent and left a fenced ship holding a live token.
            assertNoControl(lease);
            assertEquals(0L, bridge.refusedBindings(), "no grant or revoke may be refused");
        }
    }

    @Nested
    @DisplayName("a second flight console does not displace the incumbent")
    class SecondConsole {

        @Test
        @DisplayName("an uncontested acquire at a second helm does not steal the stick")
        void secondConsoleDoesNotSteal() {
            StationDescriptor spare = stations.bind(
                    SHIP_KEY, StationRoles.HELM, SECOND_CONSOLE, ControlSharing.EXCLUSIVE, tick);
            crew.place(COPILOT, SECOND_CONSOLE);
            long pilots = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            long copilots = seatAndAcquire(COPILOT_SESSION, COPILOT, spare);

            assertEquals(2, protocol.leaseCount(), "both leases are legitimately held");
            assertEquals(pilots, helm.tokenOf(SHIP_KEY).orElseThrow().id());
            assertEquals(PILOT, helm.tokenOf(SHIP_KEY).orElseThrow().holder());
            assertTrue(copilots != pilots);
            assertEquals(helmStation.id(), bridge.controllingStation(SHIP_KEY, pilots).orElseThrow());
            assertTrue(bridge.controllingStation(SHIP_KEY, copilots).isEmpty());
        }

        @Test
        @DisplayName("releasing the second lease leaves the incumbent flying")
        void releasingTheSpareDoesNotStripControl() {
            StationDescriptor spare = stations.bind(
                    SHIP_KEY, StationRoles.HELM, SECOND_CONSOLE, ControlSharing.EXCLUSIVE, tick);
            crew.place(COPILOT, SECOND_CONSOLE);
            long pilots = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            seatAndAcquire(COPILOT_SESSION, COPILOT, spare);
            protocol.release(COPILOT_SESSION, tick).orElseThrow();

            assertTrue(protocol.leaseOf(PILOT_SESSION).isPresent());
            assertEquals(
                    pilots,
                    helm.tokenOf(SHIP_KEY).orElseThrow().id(),
                    "a live helm lease must never be left with no control token");
        }

        @Test
        @DisplayName("a shared flight station behaves the same way")
        void sharedStationKeepsOneHolderFlying() {
            StationDescriptor shared = stations.bind(
                    SHIP_KEY, StationRoles.HELM, SECOND_CONSOLE, ControlSharing.SHARED, tick);
            crew.place(PILOT, SECOND_CONSOLE);
            crew.place(COPILOT, SECOND_CONSOLE);
            long pilots = seatAndAcquire(PILOT_SESSION, PILOT, shared);
            seatAndAcquire(COPILOT_SESSION, COPILOT, shared);
            assertEquals(pilots, helm.tokenOf(SHIP_KEY).orElseThrow().id());
            protocol.release(COPILOT_SESSION, tick).orElseThrow();
            assertEquals(pilots, helm.tokenOf(SHIP_KEY).orElseThrow().id());
        }

        @Test
        @DisplayName("a late end event for a superseded lease does not strip the successor")
        void lateEndEventIsIgnored() {
            long first = seatAndAcquire(PILOT_SESSION, PILOT, helmStation);
            ControlLease stale = new ControlLease(
                    first, SHIP_KEY, helmStation.id(), StationRoles.HELM, PILOT_SESSION, PILOT,
                    ControlSharing.EXCLUSIVE, tick.tick(), tick.tick() + 10L);
            protocol.release(PILOT_SESSION, tick).orElseThrow();
            long second = seatAndAcquire(COPILOT_SESSION, COPILOT, helmStation);

            bridge.onLeaseEnded(stale, LeaseEndReason.TIMED_OUT, SHIP, tick);
            assertEquals(
                    second,
                    helm.tokenOf(SHIP_KEY).orElseThrow().id(),
                    "a superseded lease's end event must not revoke the successor's control");
        }
    }

    private void assertNoControl(long lease) {
        assertTrue(
                helm.tokenOf(SHIP_KEY).isEmpty(),
                "lease " + lease + " ended, so no control token may remain");
        assertEquals(0L, bridge.controllingLease(SHIP_KEY));
    }

    private long seatAndAcquire(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(key, actor, SHIP, station.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
        return protocol.acquire(key, tick).orElseThrow().id();
    }

    private static ShipLifecycleTransition activation() {
        ShipHandle discovered = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL);
        return new ShipLifecycleTransition(
                discovered, SHIP, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(1));
    }

    // SHIP is deliberately one epoch past INITIAL so the activation transition above is legal.
}
