package dev.voidcraft.domain.station;

import static dev.voidcraft.domain.station.StationTestSupport.BRIDGE;
import static dev.voidcraft.domain.station.StationTestSupport.SHIP_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * The ship computer's yielding console claims (ADR-0137 D1): the Computer Station may take an unattended console's
 * controls, never a console somebody sits at, gives each one back the moment a crew member is granted a lease that
 * holds it, holds nothing while the computer is down, and gives way to the Captain.
 */
class ComputerConsoleClaimsTest {

    private static final ActorKey OPERATOR = new ActorKey(1);
    private static final ActorKey HELMSMAN = new ActorKey(2);
    private static final ActorKey CAPTAIN = new ActorKey(3);
    private static final ActorKey OPS = new ActorKey(4);
    private static final ActorKey PILOT = new ActorKey(5);
    private static final SessionKey OPERATOR_SESSION = new SessionKey(10, 1);
    private static final SessionKey HELMSMAN_SESSION = new SessionKey(20, 1);
    private static final SessionKey CAPTAIN_SESSION = new SessionKey(30, 1);
    private static final SessionKey OPS_SESSION = new SessionKey(40, 1);
    private static final SessionKey PILOT_SESSION = new SessionKey(50, 1);
    private static final BlockCell COMPUTER = new BlockCell(1, 0, 0);
    private static final BlockCell CHAIR = new BlockCell(2, 0, 0);
    private static final BlockCell OPERATIONS = new BlockCell(3, 0, 0);
    private static final BlockCell CONN = new BlockCell(4, 0, 0);
    private static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL.next());

    private final StationRegistry stations = new StationRegistry();
    private final StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
    private HelmSystem helm;
    private HelmLeaseBridge bridge;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private ConsoleClaims claims;
    private StationDescriptor computer;
    private StationDescriptor helmStation;
    private StationDescriptor chair;
    private StationDescriptor operations;
    private StationDescriptor conn;
    private long sequence;
    private long now = 500;
    private boolean inMatch;
    private boolean computerUp = true;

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
        claims = ConsoleClaims.composeOn(protocol, bus, bridge, sides, ship -> computerUp);
        bus.start();
        TickStamp tick = tick();
        computer = stations.bind(SHIP_KEY, StationRoles.COMPUTER, COMPUTER, ControlSharing.SHARED, tick);
        helmStation = stations.bind(SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
        chair = stations.bind(SHIP_KEY, StationRoles.CAPTAIN, CHAIR, ControlSharing.EXCLUSIVE, tick);
        operations = stations.bind(SHIP_KEY, StationRoles.OPERATIONS, OPERATIONS, ControlSharing.SHARED, tick);
        conn = stations.bind(SHIP_KEY, StationRoles.CONN, CONN, ControlSharing.EXCLUSIVE, tick);
        crew.place(OPERATOR, COMPUTER);
        crew.place(HELMSMAN, BRIDGE);
        crew.place(CAPTAIN, CHAIR);
        crew.place(OPS, OPERATIONS);
        crew.place(PILOT, CONN);
    }

    @Test
    @DisplayName("an unattended Helm is taken by the computer, and the helmsman who sits down has it back at once")
    void unattendedHelmAndManualOverride() {
        long operatorLease = seat(OPERATOR_SESSION, OPERATOR, computer);
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(fly(OPERATOR_SESSION, computer)),
                "unclaimed, the Computer Station may not fly");

        assertEquals(CommandStatus.APPLIED, run(claim(StationRoles.HELM, true)).status());
        assertTrue(claims.holds(OPERATOR_SESSION, SHIP_KEY, CommandDomain.FLIGHT));
        assertTrue(claims.claimOf(SHIP_KEY, CommandDomain.FLIGHT).orElseThrow().yielding());
        assertEquals(operatorLease, bridge.controllingLease(SHIP_KEY), "the stick went with the claim");
        assertEquals(CommandStatus.APPLIED, run(fly(OPERATOR_SESSION, computer)).status(), "the computer flies her");

        long helmLease = seat(HELMSMAN_SESSION, HELMSMAN, helmStation);
        assertEquals(0, claims.size(), "the helmsman's lease returned every claim on the Helm's domains");
        assertEquals(helmLease, bridge.controllingLease(SHIP_KEY), "and the stick came to the helmsman");
        assertEquals(CommandStatus.APPLIED, run(fly(HELMSMAN_SESSION, helmStation)).status(),
                "the helmsman flies her without asking anybody");
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(fly(OPERATOR_SESSION, computer)));
        assertEquals(0L, bridge.refusedBindings());
    }

    @Test
    @DisplayName("a console somebody sits at is refused, even a watcher holding no lease")
    void attendedConsolesAreRefused() {
        long helmLease = seat(HELMSMAN_SESSION, HELMSMAN, helmStation);
        seat(OPERATOR_SESSION, OPERATOR, computer);
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claim(StationRoles.HELM, true)));
        assertEquals(0, claims.size());
        assertEquals(helmLease, bridge.controllingLease(SHIP_KEY));

        protocol.release(HELMSMAN_SESSION, tick()).orElseThrow();
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claim(StationRoles.HELM, true)),
                "an open session at the Helm still attends it, as a crew member watching ENGAGE ALL does");
        protocol.closeSession(HELMSMAN_SESSION, tick());
        assertEquals(CommandStatus.APPLIED, run(claim(StationRoles.HELM, true)).status());
    }

    @Test
    @DisplayName("a Conn pilot attends every domain: the computer takes nothing from a single-seat ship's pilot")
    void connPilotAttendsEverything() {
        seat(PILOT_SESSION, PILOT, conn);
        seat(OPERATOR_SESSION, OPERATOR, computer);
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claim(StationRoles.HELM, true)));
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claim(StationRoles.TACTICAL, true)));
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claim(StationRoles.ENGINEERING, true)));
        assertEquals(0, claims.size());
    }

    @Test
    @DisplayName("a crew member takes back only the domains their console holds: Operations takes the beams alone")
    void overrideIsPerDomain() {
        seat(OPERATOR_SESSION, OPERATOR, computer);
        assertEquals(CommandStatus.APPLIED, run(claim(StationRoles.TACTICAL, true)).status());
        assertTrue(claims.holds(OPERATOR_SESSION, SHIP_KEY, CommandDomain.WEAPONS));
        assertTrue(claims.holds(OPERATOR_SESSION, SHIP_KEY, CommandDomain.TRACTOR));

        seat(OPS_SESSION, OPS, operations);
        assertFalse(claims.holds(OPERATOR_SESSION, SHIP_KEY, CommandDomain.TRACTOR), "the beams went to Operations");
        assertTrue(claims.holds(OPERATOR_SESSION, SHIP_KEY, CommandDomain.WEAPONS),
                "the guns stayed with the computer");
        assertTrue(claims.holds(OPERATOR_SESSION, SHIP_KEY, CommandDomain.SHIELDS));
    }

    @Test
    @DisplayName("the computer claims nothing while it is down, and holds nothing the tick it goes down")
    void computerAvailability() {
        seat(OPERATOR_SESSION, OPERATOR, computer);
        computerUp = false;
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, refusal(claim(StationRoles.HELM, true)));
        computerUp = true;
        assertEquals(CommandStatus.APPLIED, run(claim(StationRoles.HELM, true)).status());
        assertEquals(0, claims.returnYieldingUnless(ship -> computerUp, tick()), "a working computer keeps them");
        assertTrue(claims.size() > 0);

        computerUp = false;
        assertTrue(claims.returnYieldingUnless(ship -> computerUp, tick()) > 0);
        assertEquals(0, claims.size());
        assertTrue(helm.tokenOf(SHIP_KEY).isEmpty(), "with nobody at the Helm, nobody holds the stick");
    }

    @Test
    @DisplayName("the Captain's claim takes a console from the computer; the computer never takes one from the Captain")
    void captainPreemptsTheComputer() {
        seat(OPERATOR_SESSION, OPERATOR, computer);
        long captainLease = seat(CAPTAIN_SESSION, CAPTAIN, chair);
        assertEquals(CommandStatus.APPLIED, run(claim(StationRoles.HELM, true)).status());
        assertEquals(CommandStatus.APPLIED, run(captainClaim(StationRoles.HELM, true)).status());
        assertTrue(claims.holds(CAPTAIN_SESSION, SHIP_KEY, CommandDomain.FLIGHT));
        assertFalse(claims.claimOf(SHIP_KEY, CommandDomain.FLIGHT).orElseThrow().yielding());
        assertEquals(captainLease, bridge.controllingLease(SHIP_KEY));
        assertEquals(CommandStatus.APPLIED, run(fly(CAPTAIN_SESSION, chair)).status());

        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claim(StationRoles.HELM, true)),
                "the computer does not take a console back from the Captain");
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(fly(OPERATOR_SESSION, computer)),
                "with its claim gone the Computer Station holds no FLIGHT of its own");
    }

    @Test
    @DisplayName("the computer's claims end with its station's lease, and none is made on a match ship")
    void leaseEndAndMatches() {
        seat(OPERATOR_SESSION, OPERATOR, computer);
        run(claim(StationRoles.HELM, true));
        run(claim(StationRoles.ENGINEERING, true));
        assertTrue(claims.holds(OPERATOR_SESSION, SHIP_KEY, CommandDomain.POWER));
        protocol.release(OPERATOR_SESSION, tick()).orElseThrow();
        assertEquals(0, claims.size());

        protocol.acquire(OPERATOR_SESSION, tick()).orElseThrow();
        inMatch = true;
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(claim(StationRoles.HELM, true)));
        assertEquals(0, claims.size());
    }

    @Test
    @DisplayName("the computer may claim only a console with something to give, and its own role grants none")
    void whatTheComputerMayClaim() {
        seat(OPERATOR_SESSION, OPERATOR, computer);
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(claim(StationRoles.CAPTAIN, true)),
                "the Captain's console holds nothing the computer lacks");
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(claim(StationRoles.COMPUTER, true)));
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(claim(StationRoles.VIEWSCREEN, true)));

        StationPermissions none = StationPermissions.standard().withComputerRoles(java.util.Set.of());
        assertFalse(none.claimsUnattended(StationRoles.COMPUTER));
        assertTrue(StationPermissions.standard().claimsUnattended(StationRoles.COMPUTER));
        assertFalse(StationPermissions.standard().mayTakeOver(StationRoles.COMPUTER),
                "a computer role is not a takeover role");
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
        return new CommandEnvelope(OPERATOR_SESSION, ++sequence, StationCommandKinds.COMMAND_CLAIM_CONSOLE, SHIP,
                computer.id(), CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(console, take));
    }

    private CommandEnvelope captainClaim(StationRole console, boolean take) {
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
