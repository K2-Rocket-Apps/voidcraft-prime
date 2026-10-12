package dev.voidcraft.replication.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.contract.station.StationSubscription;
import dev.voidcraft.contract.station.SubscriptionDelta;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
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
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Role-scoped station projections and incremental interest changes.
 */
class StationReplicationTest {

    private static final ShipKey SHIP_KEY = new ShipKey(1);
    private static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL);
    private static final BlockCell BRIDGE = new BlockCell(0, 0, 0);
    private static final ActorKey PILOT = new ActorKey(7);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final CrewNames NAMES =
            actor -> actor.equals(PILOT) ? Optional.of("Ellis") : Optional.empty();

    private final StationRegistry stations = new StationRegistry();
    private final StationPermissions permissions = StationPermissions.standard();
    private final StationProjector projector = new StationProjector();
    private final ShipProximityPort atTheConsole =
            query -> ShipResult.of(ProximityVerdict.WITHIN);
    private StationProtocol protocol;
    private StationDescriptor helm;
    private final TickStamp tick = new TickStamp(500);

    @BeforeEach
    void setUp() {
        protocol = new StationProtocol(stations, StationPolicy.standard(), permissions, atTheConsole);
        protocol.observe(SHIP);
        helm = stations.bind(SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        protocol.openSession(
                PILOT_SESSION, PILOT, SHIP, helm.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
    }

    @Test
    @DisplayName("an unauthorized observer receives omitted seats, not redacted ones")
    void unauthorizedIsOmitted() {
        StationSessionProjection seat =
                projector.projectSeat(protocol, PILOT_SESSION, ObserverRelation.UNAUTHORIZED, NAMES);
        assertEquals(StationSessionProjection.omitted(), seat);
        assertTrue(seat.role().isEmpty());
        assertTrue(projector.projectCrew(
                protocol, SHIP_KEY, ObserverRelation.UNAUTHORIZED, NAMES).isEmpty());
        assertEquals(
                ControlLeaseProjection.omitted(),
                projector.projectControl(
                        protocol, stations, helm.id(), ObserverRelation.UNAUTHORIZED, NAMES, tick));
    }

    @Test
    @DisplayName("crew see who is seated and whether the station is held, never the lease id")
    void crewSeeSeatsWithoutServerIdentities() {
        StationSessionProjection before =
                projector.projectSeat(protocol, PILOT_SESSION, ObserverRelation.OWNER, NAMES);
        assertTrue(before.present());
        assertEquals(Optional.of(StationRoles.HELM), before.role());
        assertEquals(Optional.of("Ellis"), before.displayName());
        assertFalse(before.holdsControl());

        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        StationSessionProjection after =
                projector.projectSeat(protocol, PILOT_SESSION, ObserverRelation.OWNER, NAMES);
        assertTrue(after.holdsControl());

        ControlLeaseProjection control = projector.projectControl(
                protocol, stations, helm.id(), ObserverRelation.ALLIED, NAMES, tick);
        assertTrue(control.held());
        assertEquals(Optional.of("Ellis"), control.holderName());
        assertEquals(
                Optional.of((long) StationPolicy.standard().leaseTimeoutTicks()),
                control.remainingTicks());
    }

    @Test
    @DisplayName("an unnamed automation actor projects as an empty label rather than an actor id")
    void unnamedActorsCarryNoIdentity() {
        SessionKey automation = new SessionKey(900, 1);
        StationDescriptor second = stations.bind(
                SHIP_KEY, StationRoles.ENGINEERING, new BlockCell(1, 0, 0),
                ControlSharing.SHARED, tick);
        protocol.openSession(
                automation, new ActorKey(99), SHIP, second.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
        StationSessionProjection seat =
                projector.projectSeat(protocol, automation, ObserverRelation.OWNER, NAMES);
        assertTrue(seat.present());
        assertTrue(seat.displayName().isEmpty());
    }

    @Test
    @DisplayName("a role's interest set is exactly the domains its permissions grant")
    void interestFollowsPermissions() {
        StationSubscription engineering = projector.subscriptionFor(
                ObserverRelation.OWNER, Optional.of(StationRoles.ENGINEERING), permissions);
        // Every bridge role holds the main viewer's domain (ADR-0078 D3) as well as its own.
        assertEquals(Set.of(CommandDomain.POWER, CommandDomain.VIEWSCREEN), engineering.domains());
        StationSubscription tactical = projector.subscriptionFor(
                ObserverRelation.OWNER, Optional.of(StationRoles.TACTICAL), permissions);
        assertEquals(Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS, CommandDomain.TRACTOR,
                CommandDomain.VIEWSCREEN), tactical.domains());
        assertFalse(tactical.domains().contains(CommandDomain.POWER));
    }

    @Test
    @DisplayName("an enemy observer earns no station topics at all")
    void enemyEarnsNothing() {
        StationSubscription enemy = projector.subscriptionFor(
                ObserverRelation.UNAUTHORIZED, Optional.of(StationRoles.TACTICAL), permissions);
        assertEquals(StationSubscription.NONE, enemy);
        assertFalse(enemy.crewVisible());
        assertTrue(enemy.domains().isEmpty());
    }

    @Test
    @DisplayName("late join asks for a snapshot; a role change is only a delta")
    void lateJoinAndRoleChangeAreIncremental() {
        StationSubscription none = StationSubscription.NONE;
        StationSubscription engineering = projector.subscriptionFor(
                ObserverRelation.OWNER, Optional.of(StationRoles.ENGINEERING), permissions);
        SubscriptionDelta join = SubscriptionDelta.between(none, engineering);
        assertTrue(join.resubscribeAll());
        assertEquals(Set.of(CommandDomain.POWER, CommandDomain.VIEWSCREEN), join.added());

        StationSubscription tactical = projector.subscriptionFor(
                ObserverRelation.OWNER, Optional.of(StationRoles.TACTICAL), permissions);
        SubscriptionDelta moved = SubscriptionDelta.between(engineering, tactical);
        assertFalse(moved.resubscribeAll());
        assertEquals(Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS, CommandDomain.TRACTOR), moved.added());
        assertEquals(Set.of(CommandDomain.POWER), moved.removed(), "the viewer's domain is kept across the move");

        assertTrue(SubscriptionDelta.between(tactical, tactical).empty());
    }

    @Test
    @DisplayName("leaving the crew removes every topic the observer held and stops the crew stream")
    void leavingRemovesEverything() {
        StationSubscription tactical = projector.subscriptionFor(
                ObserverRelation.OWNER, Optional.of(StationRoles.TACTICAL), permissions);
        SubscriptionDelta left = SubscriptionDelta.between(tactical, StationSubscription.NONE);
        assertEquals(Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS, CommandDomain.TRACTOR,
                CommandDomain.VIEWSCREEN), left.removed());
        assertTrue(left.added().isEmpty());
        assertFalse(left.resubscribeAll());
        assertTrue(left.unsubscribeAll(), "the crew stream must stop, not only the domains");
    }

    @Test
    @DisplayName("an unseated owner losing entitlement is not an empty delta")
    void unseatedOwnerLosingEntitlementIsNotEmpty() {
        // An owner who is aboard but not seated holds crew visibility and no domains at all. When
        // their relation drops, both domain sets are empty, and a delta carrying only domains
        // reported empty() — so a dispatcher applying it kept streaming seats, holder names, and
        // lease countdowns to an observer no longer entitled to the ship.
        StationSubscription unseated = projector.subscriptionFor(
                ObserverRelation.OWNER, Optional.empty(), permissions);
        assertTrue(unseated.crewVisible());
        assertTrue(unseated.domains().isEmpty());

        SubscriptionDelta left = SubscriptionDelta.between(unseated, StationSubscription.NONE);
        assertTrue(left.added().isEmpty());
        assertTrue(left.removed().isEmpty());
        assertTrue(left.unsubscribeAll());
        assertFalse(left.empty(), "losing entitlement is a change the dispatcher must act on");
    }

    @Test
    @DisplayName("the crew projection lists every live seat in session order")
    void crewProjectionIsOrdered() {
        StationDescriptor second = stations.bind(
                SHIP_KEY, StationRoles.ENGINEERING, new BlockCell(2, 0, 0),
                ControlSharing.SHARED, tick);
        protocol.openSession(
                new SessionKey(50, 1), new ActorKey(11), SHIP, second.id(),
                StationAccessMode.PHYSICAL, tick).orElseThrow();
        List<StationSessionProjection> crew =
                projector.projectCrew(protocol, SHIP_KEY, ObserverRelation.OWNER, NAMES);
        assertEquals(2, crew.size());
        assertEquals(Optional.of(StationRoles.ENGINEERING), crew.get(0).role());
        assertEquals(Optional.of(StationRoles.HELM), crew.get(1).role());
    }
}
