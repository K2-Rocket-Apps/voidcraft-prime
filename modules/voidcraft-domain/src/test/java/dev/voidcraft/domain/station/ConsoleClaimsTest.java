package dev.voidcraft.domain.station;

import static dev.voidcraft.domain.station.StationTestSupport.BRIDGE;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Captain's console claims (ADR-0131): stage 6 admits the Captain in a claimed domain and refuses it to the
 * console that lost it, the Helm's stick goes with a FLIGHT claim and comes back with its end, every claim ends with
 * the Captain's lease, and no claim is made on a match ship.
 */
class ConsoleClaimsTest {

    private static final ActorKey CAPTAIN = new ActorKey(1);
    private static final ActorKey HELMSMAN = new ActorKey(2);
    private static final ActorKey GUNNER = new ActorKey(3);
    private static final SessionKey CAPTAIN_SESSION = new SessionKey(10, 1);
    private static final SessionKey HELMSMAN_SESSION = new SessionKey(20, 1);
    private static final SessionKey GUNNER_SESSION = new SessionKey(30, 1);
    private static final BlockCell CHAIR = new BlockCell(1, 0, 0);
    private static final BlockCell TACTICAL = new BlockCell(2, 0, 0);
    private static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());

    private final StationRegistry stations = new StationRegistry();
    private final StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
    private HelmSystem helm;
    private HelmLeaseBridge bridge;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private ConsoleClaims claims;
    private StationDescriptor chair;
    private StationDescriptor helmStation;
    private StationDescriptor tactical;
    private long sequence;
    private long now = 500;
    private boolean inMatch;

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
        HelmCommands helmCommands = new HelmCommands(helm);
        bridge = new HelmLeaseBridge(helmCommands, HelmLeaseBridge.PILOT_ROLES);
        protocol.addLeaseListener(bridge);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            if (!kind.equals(StationCommandKinds.HELM_SET_INTENT)
                    && !kind.equals(StationCommandKinds.COMMAND_CLAIM_CONSOLE)) {
                bus.register(StationTestSupport.unexercised(kind));
            }
        }
        bus.register(new HelmIntentHandler(helmCommands));
        MatchSides sides = new MatchSides() {
            @Override
            public Optional<SideId> sideOf(ShipKey ship) {
                return inMatch ? Optional.of(new SideId("A")) : Optional.empty();
            }

            @Override
            public Optional<ShipKey> crewShipOf(ActorKey actor) {
                return Optional.empty();
            }
        };
        claims = ConsoleClaims.composeOn(protocol, bus, bridge, sides);
        bus.start();
        TickStamp tick = tick();
        chair = stations.bind(SHIP_KEY, StationRoles.CAPTAIN, CHAIR, ControlSharing.EXCLUSIVE, tick);
        helmStation = stations.bind(SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        tactical = stations.bind(SHIP_KEY, StationRoles.TACTICAL, TACTICAL, ControlSharing.EXCLUSIVE, tick);
        crew.place(CAPTAIN, CHAIR);
        crew.place(HELMSMAN, BRIDGE);
        crew.place(GUNNER, TACTICAL);
    }

    @Test
    @DisplayName("a FLIGHT claim moves the stick to the Captain, refuses the Helm, and its return gives the stick back")
    void flightClaimAndReturn() {
        long helmLease = seat(HELMSMAN_SESSION, HELMSMAN, helmStation);
        long captainLease = seat(CAPTAIN_SESSION, CAPTAIN, chair);
        assertEquals(helmLease, bridge.controllingLease(SHIP_KEY));
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(fly(CAPTAIN_SESSION, chair)),
                "unclaimed, a Captain may not fly");

        assertEquals(CommandStatus.APPLIED, run(claim(StationRoles.HELM, true)).status());
        assertTrue(claims.holds(CAPTAIN_SESSION, SHIP_KEY, CommandDomain.FLIGHT));
        assertTrue(claims.holds(CAPTAIN_SESSION, SHIP_KEY, CommandDomain.NAVIGATION));
        assertEquals(captainLease, bridge.controllingLease(SHIP_KEY), "the stick went with the claim");
        assertEquals(CommandStatus.APPLIED, run(fly(CAPTAIN_SESSION, chair)).status(), "the Captain flies her");
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(fly(HELMSMAN_SESSION, helmStation)),
                "the Helm is told who has its controls");

        assertEquals(CommandStatus.APPLIED, run(claim(StationRoles.HELM, false)).status());
        assertEquals(0, claims.size());
        assertEquals(helmLease, bridge.controllingLease(SHIP_KEY), "the stick came back to the Helm");
        assertEquals(CommandStatus.APPLIED, run(fly(HELMSMAN_SESSION, helmStation)).status());
        assertEquals(0L, bridge.refusedBindings());
    }

    @Test
    @DisplayName("every claim ends with the Captain's lease, and the stick goes back")
    void claimsEndWithTheLease() {
        long helmLease = seat(HELMSMAN_SESSION, HELMSMAN, helmStation);
        seat(CAPTAIN_SESSION, CAPTAIN, chair);
        run(claim(StationRoles.HELM, true));
        run(claim(StationRoles.TACTICAL, true));
        assertTrue(claims.size() >= 4, "helm's and tactical's domains are held");
        protocol.release(CAPTAIN_SESSION, tick()).orElseThrow();
        assertEquals(0, claims.size(), "no claim outlives the Captain's lease");
        assertEquals(helmLease, bridge.controllingLease(SHIP_KEY));
    }

    @Test
    @DisplayName("a FLIGHT claim on a ship with nobody at the Helm takes the stick, and its return lets go of it")
    void flightClaimWithNoHelm() {
        long captainLease = seat(CAPTAIN_SESSION, CAPTAIN, chair);
        assertEquals(CommandStatus.APPLIED, run(claim(StationRoles.HELM, true)).status());
        assertEquals(captainLease, bridge.controllingLease(SHIP_KEY));
        run(claim(StationRoles.HELM, false));
        assertTrue(helm.tokenOf(SHIP_KEY).isEmpty(), "nobody holds the stick");
    }

    @Test
    @DisplayName("a WEAPONS claim refuses the Tactical console its domain until it is handed back")
    void weaponsClaim() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        seat(CAPTAIN_SESSION, CAPTAIN, chair);
        run(claim(StationRoles.TACTICAL, true));
        assertTrue(claims.claimedByOther(GUNNER_SESSION, SHIP_KEY, CommandDomain.WEAPONS));
        assertTrue(claims.claimedByOther(GUNNER_SESSION, SHIP_KEY, CommandDomain.SHIELDS));
        run(claim(StationRoles.TACTICAL, false));
        assertEquals(0, claims.size());
    }

    @Test
    @DisplayName("only a role the table lets take over may claim, and only a console with something to give")
    void whoMayClaim() {
        seat(HELMSMAN_SESSION, HELMSMAN, helmStation);
        CommandEnvelope fromHelm = new CommandEnvelope(HELMSMAN_SESSION, ++sequence,
                StationCommandKinds.COMMAND_CLAIM_CONSOLE, SHIP, helmStation.id(), CommandTarget.NONE,
                new CommandPayload.ConsoleClaimPayload(StationRoles.TACTICAL, true));
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(fromHelm), "the Helm holds no COMMAND");
        seat(CAPTAIN_SESSION, CAPTAIN, chair);
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(claim(StationRoles.VIEWSCREEN, true)),
                "the viewscreen has nothing the Captain lacks");
        assertEquals(0, claims.size());
    }

    @Test
    @DisplayName("no claim is made on a ship a match owns, until ADR-0120 Amendment 1 A5 is accepted")
    void noClaimsInAMatch() {
        seat(CAPTAIN_SESSION, CAPTAIN, chair);
        inMatch = true;
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(claim(StationRoles.HELM, true)));
        assertEquals(0, claims.size());
    }

    // ------------------------------------------------------------------ helpers

    private TickStamp tick() {
        return new TickStamp(now++);
    }

    private long seat(SessionKey key, ActorKey actor, StationDescriptor station) {
        TickStamp tick = tick();
        protocol.openSession(key, actor, SHIP, station.id(), StationAccessMode.PHYSICAL, tick).orElseThrow();
        return protocol.acquire(key, tick).orElseThrow().id();
    }

    private CommandEnvelope claim(StationRole console, boolean take) {
        return new CommandEnvelope(CAPTAIN_SESSION, ++sequence, StationCommandKinds.COMMAND_CLAIM_CONSOLE, SHIP,
                chair.id(), CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(console, take));
    }

    private CommandEnvelope fly(SessionKey session, StationDescriptor station) {
        return new CommandEnvelope(session, ++sequence, StationCommandKinds.HELM_SET_INTENT, SHIP, station.id(),
                CommandTarget.NONE, new CommandPayload.HelmIntentPayload(HelmIntent.HOLD));
    }

    private CommandAcknowledgement run(CommandEnvelope envelope) {
        TickStamp tick = tick();
        CommandAcknowledgement submitted = bus.submit(envelope, tick);
        if (submitted.status() == CommandStatus.REJECTED) {
            return submitted;
        }
        List<CommandAcknowledgement> drained = bus.drain(tick);
        return drained.stream().filter(ack -> ack.sequence() == envelope.sequence()).findFirst().orElseThrow();
    }

    private StationFaultCode refusal(CommandEnvelope envelope) {
        CommandAcknowledgement ack = run(envelope);
        assertEquals(CommandStatus.REJECTED, ack.status(), "expected a refusal for " + envelope.kind());
        return ack.reason().orElseThrow();
    }
}
