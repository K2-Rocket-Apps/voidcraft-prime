package dev.voidcraft.domain.station;

import static dev.voidcraft.domain.station.StationTestSupport.BRIDGE;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #314: a match ship's consoles admit only her crew and server seats, on opening a session, on taking the lease,
 * on a Captain's takeover and on every command's stage 7; outside a match the check admits everyone.
 */
class StationMembershipTest {

    private static final ShipKey ENEMY_SHIP = new ShipKey(2);
    private static final SideId A = new SideId("A");
    private static final SideId B = new SideId("B");
    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey RAIDER = new ActorKey(8);
    private static final ActorKey CAPTAIN = new ActorKey(9);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final SessionKey RAIDER_SESSION = new SessionKey(200, 1);
    private static final SessionKey CAPTAIN_CHAIR = new SessionKey(300, 1);
    private static final SessionKey CAPTAIN_AT_HELM = new SessionKey(301, 1);

    private final StationRegistry registry = new StationRegistry();
    private final StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
    private final MatchSideRegistry sides = new MatchSideRegistry();
    private final TickStamp tick = new TickStamp(500);
    private StationProtocol protocol;
    private StationDescriptor helm;
    private StationDescriptor captainChair;

    @BeforeEach
    void setUp() {
        protocol = new StationProtocol(registry, StationPolicy.standard(), StationPermissions.standard(), crew,
                Optional.empty(), sides);
        protocol.observe(SHIP);
        helm = registry.bind(SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        captainChair = registry.bind(SHIP_KEY, StationRoles.CAPTAIN, new BlockCell(1, 0, 0),
                ControlSharing.EXCLUSIVE, tick);
        for (ActorKey actor : new ActorKey[] {PILOT, RAIDER, CAPTAIN}) {
            crew.place(actor, BRIDGE);
        }
    }

    /** Side A's ship is ours; the raider crews side B's. */
    private void match() {
        sides.assignShip(SHIP_KEY, A);
        sides.assignShip(ENEMY_SHIP, B);
        sides.assignCrew(PILOT, SHIP_KEY);
        sides.assignCrew(CAPTAIN, SHIP_KEY);
        sides.assignCrew(RAIDER, ENEMY_SHIP);
    }

    private StationResult<StationSession> open(SessionKey key, ActorKey actor, StationDescriptor station,
            StationAccessMode access) {
        return protocol.openSession(key, actor, SHIP, station.id(), access, tick);
    }

    @Test
    @DisplayName("outside a match anyone who reaches a console is seated, as before")
    void outsideAMatchNothingChanges() {
        assertTrue(open(RAIDER_SESSION, RAIDER, helm, StationAccessMode.PHYSICAL).isAvailable());
        assertTrue(protocol.acquire(RAIDER_SESSION, tick).isAvailable());
    }

    @Test
    @DisplayName("a side-B player standing at a side-A console is refused as NOT_CREW, and seated nowhere")
    void anEnemyIsRefusedOnOpen() {
        match();
        StationResult<StationSession> refused = open(RAIDER_SESSION, RAIDER, helm, StationAccessMode.PHYSICAL);
        assertEquals(StationFaultCode.NOT_CREW, refused.fault().orElseThrow().code());
        assertEquals(SHIP_KEY, refused.fault().orElseThrow().ship().orElseThrow());
        assertEquals(0, protocol.sessionCount());
        assertEquals(StationFaultCode.NOT_CREW,
                open(RAIDER_SESSION, RAIDER, captainChair, StationAccessMode.PHYSICAL).fault().orElseThrow().code(),
                "the Captain's chair too, so no takeover can start from it");
    }

    @Test
    @DisplayName("a player who crews no match ship is refused too: a bystander is not crew")
    void aBystanderIsRefused() {
        match();
        ActorKey bystander = new ActorKey(42);
        crew.place(bystander, BRIDGE);
        assertEquals(StationFaultCode.NOT_CREW, open(new SessionKey(400, 1), bystander, helm,
                StationAccessMode.PHYSICAL).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("her own crew are seated and take the lease; a server seat acts for her and is seated too")
    void crewAndServerSeatsAreAdmitted() {
        match();
        assertTrue(open(PILOT_SESSION, PILOT, helm, StationAccessMode.PHYSICAL).isAvailable());
        assertTrue(protocol.acquire(PILOT_SESSION, tick).isAvailable());
        assertTrue(open(new SessionKey(900, 1), new ActorKey(900), captainChair, StationAccessMode.SERVER)
                .isAvailable(), "a server seat inherits the ship it sits on");
    }

    @Test
    @DisplayName("a Captain taken off her crew cannot take the Helm: the takeover is refused as NOT_CREW")
    void captainTakeoverIsRefusedOnceNotCrew() {
        match();
        open(PILOT_SESSION, PILOT, helm, StationAccessMode.PHYSICAL).orElseThrow();
        open(CAPTAIN_CHAIR, CAPTAIN, captainChair, StationAccessMode.PHYSICAL).orElseThrow();
        open(CAPTAIN_AT_HELM, CAPTAIN, helm, StationAccessMode.PHYSICAL).orElseThrow();
        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        // Reassigned to the other side's ship while still seated in this one's chair.
        sides.assignCrew(CAPTAIN, ENEMY_SHIP);
        assertEquals(StationFaultCode.NOT_CREW,
                protocol.takeOver(CAPTAIN_AT_HELM, tick).fault().orElseThrow().code());
        assertTrue(protocol.leaseOf(PILOT_SESSION).isPresent(), "the pilot keeps the Helm");
        assertEquals(StationFaultCode.NOT_CREW, protocol.requireContext(CAPTAIN_AT_HELM).fault().orElseThrow().code(),
                "and every later command of hers fails stage 7");
        // Her own crew's Captain still takes it over, exactly as outside a match.
        sides.assignCrew(CAPTAIN, SHIP_KEY);
        assertTrue(protocol.takeOver(CAPTAIN_AT_HELM, tick).isAvailable());
    }

    @Test
    @DisplayName("a handover to someone who is not her crew is refused and leaves the holder holding")
    void aTransferToAnEnemyIsRefused() {
        match();
        open(PILOT_SESSION, PILOT, helm, StationAccessMode.PHYSICAL).orElseThrow();
        SessionKey friend = new SessionKey(500, 1);
        ActorKey friendActor = new ActorKey(50);
        crew.place(friendActor, BRIDGE);
        sides.assignCrew(friendActor, SHIP_KEY);
        open(friend, friendActor, helm, StationAccessMode.PHYSICAL).orElseThrow();
        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        sides.assignCrew(friendActor, ENEMY_SHIP);
        assertEquals(StationFaultCode.NOT_CREW, protocol.transfer(PILOT_SESSION, friend, tick)
                .fault().orElseThrow().code());
        assertTrue(protocol.leaseOf(PILOT_SESSION).isPresent());
    }

    @Test
    @DisplayName("once the match clears its sides, the console admits anyone again")
    void aClearedMatchAdmitsEveryone() {
        match();
        assertEquals(StationFaultCode.NOT_CREW,
                open(RAIDER_SESSION, RAIDER, helm, StationAccessMode.PHYSICAL).fault().orElseThrow().code());
        sides.clear();
        assertTrue(open(RAIDER_SESSION, RAIDER, helm, StationAccessMode.PHYSICAL).isAvailable());
    }

    @Test
    @DisplayName("a crew member taken off her crew is not renewed in her seat: the session closes and the Helm is free")
    void aDismissedCrewMemberLosesTheSeatOnRenewal() {
        match();
        open(PILOT_SESSION, PILOT, helm, StationAccessMode.PHYSICAL).orElseThrow();
        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        assertTrue(protocol.touch(PILOT_SESSION, tick).isAvailable(), "her crew is renewed");
        sides.dismissCrew(PILOT);
        assertEquals(StationFaultCode.NOT_CREW, protocol.touch(PILOT_SESSION, tick).fault().orElseThrow().code());
        assertTrue(protocol.session(PILOT_SESSION).isEmpty(), "the seat is closed");
        assertEquals(0, protocol.leasesAt(helm.id()).size(), "and the Helm is free for her crew");
        // The un-migrated power-switch path asks for membership too, not only a session and a lease.
        StationDescriptor engineering = registry.bind(SHIP_KEY, StationRoles.ENGINEERING, BRIDGE.offset(0, 0, 1),
                ControlSharing.SHARED, tick);
        crew.place(CAPTAIN, BRIDGE.offset(0, 0, 1));
        open(CAPTAIN_CHAIR, CAPTAIN, engineering, StationAccessMode.PHYSICAL).orElseThrow();
        protocol.acquire(CAPTAIN_CHAIR, tick).orElseThrow();
        StationSwitchAuthority switches = new StationSwitchAuthority(protocol);
        assertTrue(switches.maySwitch(CAPTAIN, SHIP_KEY));
        sides.dismissCrew(CAPTAIN);
        assertTrue(!protocol.admitted(protocol.session(CAPTAIN_CHAIR).orElseThrow()));
        assertTrue(!switches.maySwitch(CAPTAIN, SHIP_KEY),
                "nor may she throw a breaker through a seat she still holds");
    }
}
