package dev.voidcraft.application.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.application.station.PhysicalStationHost;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.domain.station.AdmittedCommand;
import dev.voidcraft.domain.station.ConsoleClaims;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationCommandHandler;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The shipboard computer link and the computer's console claims through the real station pipeline (ADR-0137 D1, D3,
 * D5): a player aboard and unseated holds a REMOTE session at the Computer Station, only while aboard, never beside a
 * seat of their own, and with nothing the station does not have; through it they take unattended consoles, give them
 * back to the crew, and stand automation down only when asked.
 */
class ComputerLinkTest {

    private static final ActorKey PLAYER = new ActorKey(7);
    private static final ActorKey HELMSMAN = new ActorKey(8);
    private static final BlockCell COMPUTER_CELL = new BlockCell(1, 8, 1);
    private static final BlockCell HELM_CELL = new BlockCell(2, 8, 2);
    private static final BlockCell CHAIR_CELL = new BlockCell(3, 8, 3);

    private final FakeShipWorld world = FakeShipWorld.withOnePlateShip();
    private final ShipKey ship = world.directory().activeShips().iterator().next().ship();
    private final ShipHandle handle = world.handleOf(ship);
    private final Map<ActorKey, ShipHandle> aboard = new HashMap<>();
    private final List<String> closed = new ArrayList<>();
    private final FakeAutomation automation = new FakeAutomation();
    private boolean linksAllowed = true;
    private boolean computerUp = true;
    private final Set<ShipKey> matchShips = new java.util.HashSet<>();
    private static final SideId MATCH_SIDE = new SideId("a");
    private StationRegistry registry;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationGateway gateway;
    private ConsoleClaims claims;
    private ComputerLinks links;
    private StationDescriptor computer;
    private StationDescriptor helm;
    private StationDescriptor chair;

    private void compose(StationPolicy policy) {
        registry = new StationRegistry();
        protocol = new StationProtocol(registry, policy, StationPermissions.standard(), world.proximity());
        protocol.observe(handle);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            if (!kind.equals(StationCommandKinds.COMMAND_CLAIM_CONSOLE)) {
                bus.register(applies(kind));
            }
        }
        claims = ConsoleClaims.composeOn(protocol, bus, ConsoleClaims.FlightHandover.NONE, noMatch(),
                key -> computerUp);
        bus.start();
        gateway = new StationGateway(registry, protocol, bus, world.locator(), world.state());
        gateway.useClaims(claims);
        gateway.useLeaseYield(automation);
        links = new ComputerLinks(gateway, new ComputerLinks.Ports() {
            @Override
            public Optional<ShipHandle> carrying(ActorKey actor) {
                return Optional.ofNullable(aboard.get(actor));
            }

            @Override
            public boolean computerOperational(ShipKey key) {
                return computerUp;
            }
        }, () -> linksAllowed);
        links.onClosed((link, why) -> closed.add(why.name()));
        computer = bind(COMPUTER_CELL, StationRoles.COMPUTER, ControlSharing.SHARED);
        helm = bind(HELM_CELL, StationRoles.HELM, ControlSharing.EXCLUSIVE);
        chair = bind(CHAIR_CELL, StationRoles.CAPTAIN, ControlSharing.EXCLUSIVE);
    }

    private void compose() {
        compose(StationPolicy.standard().withRemoteRoles(Set.of(StationRoles.COMPUTER)));
    }

    @Test
    @DisplayName("a player aboard with no seat holds a REMOTE session at the Computer Station, with its role and lease")
    void opensALink() {
        compose();
        aboard.put(PLAYER, handle);
        ComputerLinks.Opened opened = links.open(PLAYER, now());
        assertEquals(ComputerLinks.Outcome.OPEN, opened.outcome());
        ComputerLinks.Link link = opened.link().orElseThrow();
        assertEquals(computer.id(), link.station());
        assertEquals(StationAccessMode.REMOTE, gateway.session(link.session()).orElseThrow().access());
        assertEquals(StationRoles.COMPUTER, gateway.session(link.session()).orElseThrow().role());
        assertTrue(gateway.leaseOf(link.session()).isPresent());
        assertEquals(link, links.open(PLAYER, now()).link().orElseThrow(), "asking again answers the same link");
        assertEquals(1, links.size());

        assertEquals(StationFaultCode.NO_PERMISSION, refusal(links.submit(PLAYER, StationCommandKinds.HELM_SET_THROTTLE,
                CommandTarget.NONE, new CommandPayload.HelmThrottlePayload(500, false), now())),
                "a link holds nothing the Computer Station does not: no FLIGHT of its own");
    }

    @Test
    @DisplayName("a link is refused off the ship, beside a seat, with no station, with the computer down, or by policy")
    void refusals() {
        compose();
        assertEquals(ComputerLinks.Outcome.NOT_ABOARD, links.open(PLAYER, now()).outcome());
        aboard.put(PLAYER, handle);
        computerUp = false;
        assertEquals(ComputerLinks.Outcome.COMPUTER_OFFLINE, links.open(PLAYER, now()).outcome());
        computerUp = true;
        linksAllowed = false;
        assertEquals(ComputerLinks.Outcome.DISABLED, links.open(PLAYER, now()).outcome());
        linksAllowed = true;

        world.placeActor(ship, PLAYER, HELM_CELL);
        SessionKey seat = PhysicalStationHost.sessionKeyOf(PLAYER);
        gateway.openSession(seat, PLAYER, handle, helm.id(), StationAccessMode.PHYSICAL, now()).orElseThrow();
        assertEquals(ComputerLinks.Outcome.SEATED, links.open(PLAYER, now()).outcome());
        gateway.closeSession(seat, now());

        gateway.unbindStation(computer.id(), now());
        assertEquals(ComputerLinks.Outcome.NO_STATION, links.open(PLAYER, now()).outcome());
        assertEquals(0, links.size());
    }

    @Test
    @DisplayName("a server whose policy does not list the computer role refuses the link at stage 7")
    void policyRefusesRemote() {
        compose(StationPolicy.standard());
        aboard.put(PLAYER, handle);
        ComputerLinks.Opened opened = links.open(PLAYER, now());
        assertEquals(ComputerLinks.Outcome.REFUSED, opened.outcome());
        assertEquals(StationFaultCode.WRONG_CONTEXT, opened.fault().orElseThrow());
        assertEquals(0, links.size());
    }

    @Test
    @DisplayName("the watchdog closes a link when its player leaves the ship, and no command goes out before it does")
    void leavingTheShipClosesIt() {
        compose();
        aboard.put(PLAYER, handle);
        SessionKey session = links.open(PLAYER, now()).link().orElseThrow().session();
        aboard.remove(PLAYER);
        assertTrue(links.submit(PLAYER, StationCommandKinds.VIEWSCREEN_REQUEST_VIEW, CommandTarget.NONE,
                viewerPayload(), now()).isEmpty(), "a link is never used from outside the hull");
        assertEquals(0, links.size());
        assertTrue(gateway.session(session).isEmpty(), "and its session is closed");
        assertEquals(List.of("NOT_ABOARD"), closed);
    }

    @Test
    @DisplayName("the watchdog closes a link on the computer going down, the station going, or the player sitting down")
    void watchdog() {
        compose();
        aboard.put(PLAYER, handle);
        links.open(PLAYER, now());
        computerUp = false;
        tickPastWatch();
        assertEquals(0, links.size());
        computerUp = true;

        links.open(PLAYER, now());
        world.placeActor(ship, PLAYER, HELM_CELL);
        gateway.openSession(PhysicalStationHost.sessionKeyOf(PLAYER), PLAYER, handle, helm.id(),
                StationAccessMode.PHYSICAL, now()).orElseThrow();
        tickPastWatch();
        assertEquals(0, links.size());
        gateway.closeSession(PhysicalStationHost.sessionKeyOf(PLAYER), now());

        links.open(PLAYER, now());
        gateway.unbindStation(computer.id(), now());
        tickPastWatch();
        assertEquals(0, links.size());
        assertEquals(List.of("COMPUTER_OFFLINE", "SEATED", "STATION_LOST"), closed);
    }

    @Test
    @DisplayName("a link renews its session and lease while its player stays aboard")
    void staysOpenWhileAboard() {
        compose();
        aboard.put(PLAYER, handle);
        SessionKey session = links.open(PLAYER, now()).link().orElseThrow().session();
        for (int i = 0; i < 400; i++) {
            world.advanceTick();
            links.tick(now());
            protocol.expire(now());
        }
        assertEquals(1, links.size());
        assertTrue(gateway.leaseOf(session).isPresent(), "twenty seconds on, the lease is still held");
    }

    @Test
    @DisplayName("over a link the computer takes the unattended Helm, flies, and gives it back to the helmsman at once")
    void claimsOverALink() {
        compose();
        aboard.put(PLAYER, handle);
        links.open(PLAYER, now());
        assertEquals(CommandStatus.APPLIED, run(links.submit(PLAYER, StationCommandKinds.COMMAND_CLAIM_CONSOLE,
                CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(StationRoles.HELM, true), now()))
                .status());
        assertEquals(CommandStatus.APPLIED, run(links.submit(PLAYER, StationCommandKinds.HELM_SET_THROTTLE,
                CommandTarget.NONE, new CommandPayload.HelmThrottlePayload(500, false), now())).status(),
                "the claim admits the link's flight command");
        assertEquals(ComputerConsoles.State.YOURS, stateOf(StationRoles.HELM));

        world.placeActor(ship, HELMSMAN, HELM_CELL);
        SessionKey helmsman = PhysicalStationHost.sessionKeyOf(HELMSMAN);
        gateway.openSession(helmsman, HELMSMAN, handle, helm.id(), StationAccessMode.PHYSICAL, now()).orElseThrow();
        gateway.acquire(helmsman, now()).orElseThrow();
        assertFalse(claims.claimsOn(ship).stream().anyMatch(claim -> claim.domain() == CommandDomain.FLIGHT),
                "the helmsman's lease returned the claim");
        assertEquals(ComputerConsoles.State.CREWED, stateOf(StationRoles.HELM));
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(links.submit(PLAYER, StationCommandKinds.HELM_SET_THROTTLE,
                CommandTarget.NONE, new CommandPayload.HelmThrottlePayload(500, false), now())));

        aboard.remove(PLAYER);
        tickPastWatch();
        assertEquals(0, links.size());
    }

    @Test
    @DisplayName("automation keeps its console until the speaker asks; then it stands down as for a crew member's key")
    void automationOnlyOnRequest() {
        compose();
        aboard.put(PLAYER, handle);
        SessionKey link = links.open(PLAYER, now()).link().orElseThrow().session();
        automation.seatAt(helm.id());
        assertEquals(ComputerConsoles.State.AUTOMATION, stateOf(StationRoles.HELM));
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claimHelm()), "automation is respected by default");
        assertTrue(automation.seated());

        assertEquals(1, gateway.yieldRoleTo(link, StationRoles.HELM, now()));
        assertFalse(automation.seated());
        assertEquals(CommandStatus.APPLIED, run(claimHelm()).status());
        assertEquals(ComputerConsoles.State.YOURS, stateOf(StationRoles.HELM));
    }

    @Test
    @DisplayName("every link that ends is reported to the stores keyed by its session, however it ends")
    void endedLinksAreForgotten() {
        // Review, 2026-10-24: a link's projections were kept under its own session id for the server's life.
        compose();
        List<SessionKey> forgotten = new ArrayList<>();
        links.onEnded(link -> forgotten.add(link.session()));
        aboard.put(PLAYER, handle);
        SessionKey first = links.open(PLAYER, now()).link().orElseThrow().session();
        assertTrue(links.close(PLAYER, now(), ComputerLinks.Outcome.CLOSED_BY_PLAYER));
        SessionKey second = links.open(PLAYER, now()).link().orElseThrow().session();
        aboard.remove(PLAYER);
        tickPastWatch();
        assertEquals(List.of(first, second), forgotten, "closed by the player, and by the watchdog");
    }

    @Test
    @DisplayName("automation is never stood down for a claim refused afterwards: a match ship, a computer that is down")
    void noYieldForAClaimThatWouldFail() {
        // Review, 2026-10-24: the yield ran before the match and computer checks, so a crew member could stand
        // ENGAGE ALL down on a match ship and leave the console with nobody.
        compose();
        aboard.put(PLAYER, handle);
        SessionKey link = links.open(PLAYER, now()).link().orElseThrow().session();
        automation.seatAt(helm.id());
        matchShips.add(ship);
        assertEquals(0, gateway.yieldRoleTo(link, StationRoles.HELM, now()));
        assertTrue(automation.seated(), "a match ship's automation keeps its console");
        matchShips.clear();

        computerUp = false;
        assertEquals(0, gateway.yieldRoleTo(link, StationRoles.HELM, now()));
        assertTrue(automation.seated(), "no claim can stand while her computer is down");
        computerUp = true;

        assertEquals(1, gateway.yieldRoleTo(link, StationRoles.HELM, now()));
        assertFalse(automation.seated());
    }

    @Test
    @DisplayName("a console a crew member attends costs the crew no automation, and the Captain's claim shows by name")
    void yieldNeedsAnUnattendedConsole() {
        compose();
        aboard.put(PLAYER, handle);
        SessionKey link = links.open(PLAYER, now()).link().orElseThrow().session();
        automation.seatAt(helm.id());
        world.placeActor(ship, HELMSMAN, HELM_CELL);
        SessionKey watcher = PhysicalStationHost.sessionKeyOf(HELMSMAN);
        gateway.openSession(watcher, HELMSMAN, handle, helm.id(), StationAccessMode.PHYSICAL, now()).orElseThrow();
        assertEquals(ComputerConsoles.State.CREWED, stateOf(StationRoles.HELM));
        assertEquals(0, gateway.yieldRoleTo(link, StationRoles.HELM, now()));
        assertTrue(automation.seated(), "a watching crew member's automation stays at work");

        ActorKey captain = new ActorKey(9);
        world.placeActor(ship, captain, CHAIR_CELL);
        SessionKey chairSession = PhysicalStationHost.sessionKeyOf(captain);
        gateway.openSession(chairSession, captain, handle, chair.id(), StationAccessMode.PHYSICAL, now())
                .orElseThrow();
        gateway.acquire(chairSession, now()).orElseThrow();
        assertEquals(CommandStatus.APPLIED, run(Optional.of(gateway.submit(new dev.voidcraft.model.station
                .CommandEnvelope(chairSession, 1, StationCommandKinds.COMMAND_CLAIM_CONSOLE, handle, chair.id(),
                        CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(StationRoles.ENGINEERING, true)),
                now()))).status());
        assertEquals(ComputerConsoles.State.CAPTAIN, stateOf(StationRoles.ENGINEERING));
        assertEquals(ComputerConsoles.State.FREE, stateOf(StationRoles.SCIENCE));
    }

    // ------------------------------------------------------------------ helpers

    private Optional<CommandAcknowledgement> claimHelm() {
        return links.submit(PLAYER, StationCommandKinds.COMMAND_CLAIM_CONSOLE, CommandTarget.NONE,
                new CommandPayload.ConsoleClaimPayload(StationRoles.HELM, true), now());
    }

    private ComputerConsoles.State stateOf(StationRole role) {
        SessionKey link = links.linkOf(PLAYER).orElseThrow().session();
        return new ComputerConsoles(gateway).of(link).stream().filter(console -> console.role().equals(role))
                .findFirst().orElseThrow().state();
    }

    private void tickPastWatch() {
        for (int i = 0; i <= ComputerLinks.WATCH_INTERVAL_TICKS; i++) {
            world.advanceTick();
            links.tick(now());
        }
    }

    private CommandAcknowledgement run(Optional<CommandAcknowledgement> submitted) {
        CommandAcknowledgement ack = submitted.orElseThrow();
        if (ack.status() == CommandStatus.REJECTED) {
            return ack;
        }
        return bus.drain(now()).stream()
                .filter(drained -> drained.session().equals(ack.session()) && drained.sequence() == ack.sequence())
                .findFirst().orElseThrow();
    }

    private StationFaultCode refusal(Optional<CommandAcknowledgement> submitted) {
        CommandAcknowledgement ack = run(submitted);
        assertEquals(CommandStatus.REJECTED, ack.status());
        return ack.reason().orElseThrow();
    }

    private static CommandPayload viewerPayload() {
        return new CommandPayload.ViewerRequestPayload(dev.voidcraft.model.viewscreen.ViewerRequest.SHOW_FWD);
    }

    private StationDescriptor bind(BlockCell cell, StationRole role, ControlSharing sharing) {
        return gateway.bindPlacedStation(world.frameOf(ship).dimension(), cell, role, sharing, now()).station()
                .orElseThrow();
    }

    private TickStamp now() {
        return world.tick();
    }

    private MatchSides noMatch() {
        return new MatchSides() {
            @Override
            public Optional<SideId> sideOf(ShipKey key) {
                return matchShips.contains(key) ? Optional.of(MATCH_SIDE) : Optional.empty();
            }

            @Override
            public Optional<ShipKey> crewShipOf(ActorKey actor) {
                return Optional.empty();
            }
        };
    }

    private static StationCommandHandler applies(StationCommandKind kind) {
        return new StationCommandHandler() {
            @Override
            public StationCommandKind kind() {
                return kind;
            }

            @Override
            public boolean accepts(CommandPayload payload, CommandTarget target) {
                return true;
            }

            @Override
            public Optional<StationFault> apply(AdmittedCommand command) {
                return Optional.empty();
            }
        };
    }

    /** One server seat at the Helm that gives way to the crew, as ENGAGE ALL's does. */
    private final class FakeAutomation implements LeaseYield {

        private final SessionKey seat = new SessionKey(Long.MAX_VALUE - 99, 1);
        private StationId at;

        void seatAt(StationId station) {
            gateway.openSession(seat, new ActorKey(999), handle, station, StationAccessMode.SERVER, now())
                    .orElseThrow();
            protocol.acquire(seat, now()).orElseThrow();
            at = station;
        }

        boolean seated() {
            return gateway.session(seat).isPresent();
        }

        @Override
        public boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick) {
            if (at == null || !station.equals(at) || claimant.equals(seat)) {
                return false;
            }
            gateway.closeSession(seat, tick);
            at = null;
            return true;
        }

        @Override
        public boolean ownsSession(SessionKey session) {
            return session.equals(seat);
        }
    }
}
