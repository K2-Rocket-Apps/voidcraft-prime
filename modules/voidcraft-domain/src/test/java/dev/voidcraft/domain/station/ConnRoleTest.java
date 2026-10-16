package dev.voidcraft.domain.station;

import static dev.voidcraft.domain.station.StationTestSupport.BRIDGE;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The single-seat Conn (ADR-0129): every domain, the airlock, and the stick, and nothing more.
 */
class ConnRoleTest {

    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey HELMSMAN = new ActorKey(8);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final SessionKey HELMSMAN_SESSION = new SessionKey(200, 1);
    private static final BlockCell HELM_CONSOLE = new BlockCell(2, 0, 0);
    private static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());

    private final StationRegistry stations = new StationRegistry();
    private final StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
    private HelmSystem helm;
    private HelmLeaseBridge bridge;
    private StationProtocol protocol;
    private StationDescriptor conn;
    private final TickStamp tick = new TickStamp(500);

    @BeforeEach
    void setUp() {
        ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
        PropulsionSystem propulsion = new PropulsionSystem(registry);
        helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry));
        helm.onLifecycleTransition(new ShipLifecycleTransition(
                new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL), SHIP, ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(1)));
        protocol = new StationProtocol(stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        protocol.observe(SHIP);
        bridge = new HelmLeaseBridge(new HelmCommands(helm), Set.of(StationRoles.HELM, StationRoles.CONN));
        protocol.addLeaseListener(bridge);
        conn = stations.bind(SHIP_KEY, StationRoles.CONN, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        crew.place(PILOT, BRIDGE);
        crew.place(HELMSMAN, HELM_CONSOLE);
    }

    @Test
    @DisplayName("the Conn holds every command domain the bridge's roles hold between them")
    void holdsEveryDomain() {
        StationPermissions permissions = StationPermissions.standard();
        EnumSet<CommandDomain> union = EnumSet.noneOf(CommandDomain.class);
        for (var role : StationRoles.builtIn()) {
            if (!role.equals(StationRoles.CONN)) {
                for (CommandDomain domain : CommandDomain.values()) {
                    if (permissions.allows(role, domain)) {
                        union.add(domain);
                    }
                }
            }
        }
        for (CommandDomain domain : union) {
            assertTrue(permissions.allows(StationRoles.CONN, domain), "the Conn must hold " + domain);
        }
        assertTrue(permissions.mayAccessExterior(StationRoles.CONN), "her one airlock is worked from the Conn");
        assertFalse(permissions.mayTakeOver(StationRoles.CONN), "a Conn seat preempts nobody's lease");
    }

    @Test
    @DisplayName("a Conn lease holds the stick")
    void connLeaseGrantsFlight() {
        long lease = seatAndAcquire(PILOT_SESSION, PILOT, conn);
        assertTrue(helm.tokenOf(SHIP_KEY).filter(token -> token.id() == lease).isPresent());
        assertEquals(lease, bridge.controllingLease(SHIP_KEY));
        protocol.release(PILOT_SESSION, tick).orElseThrow();
        assertTrue(helm.tokenOf(SHIP_KEY).isEmpty(), "releasing the Conn lets go of the stick");
    }

    @Test
    @DisplayName("a Conn sat in after a Helm does not take the stick from the incumbent")
    void connDoesNotDisplaceAHelm() {
        StationDescriptor helmStation =
                stations.bind(SHIP_KEY, StationRoles.HELM, HELM_CONSOLE, ControlSharing.EXCLUSIVE, tick);
        long helmLease = seatAndAcquire(HELMSMAN_SESSION, HELMSMAN, helmStation);
        seatAndAcquire(PILOT_SESSION, PILOT, conn);
        assertEquals(helmLease, bridge.controllingLease(SHIP_KEY));
        assertEquals(0L, bridge.refusedBindings());
    }

    @Test
    @DisplayName("a bridge with no flight role is refused")
    void bridgeNeedsARole() {
        assertThrows(IllegalArgumentException.class,
                () -> new HelmLeaseBridge(new HelmCommands(helm), Set.of()));
    }

    private long seatAndAcquire(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(key, actor, SHIP, station.id(), StationAccessMode.PHYSICAL, tick).orElseThrow();
        return protocol.acquire(key, tick).orElseThrow().id();
    }
}
