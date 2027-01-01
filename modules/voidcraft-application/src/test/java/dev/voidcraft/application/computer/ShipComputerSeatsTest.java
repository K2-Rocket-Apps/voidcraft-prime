package dev.voidcraft.application.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Each ship's own computer seat through the real station pipeline (ADR-0141 D1, D2): a server session at her Computer
 * Station under her own actor, opened without any player's seat and with the server's standard policy, holding nothing
 * the Computer Station does not; through it the computer takes unattended consoles, keeps them while no crew member
 * wants them whoever gave the order, gives them back to the crew at once, and loses them all when her computer stops.
 */
class ShipComputerSeatsTest {

    private static final ActorKey HELMSMAN = new ActorKey(8);
    private static final BlockCell COMPUTER_CELL = new BlockCell(1, 8, 1);
    private static final BlockCell HELM_CELL = new BlockCell(2, 8, 2);
    private static final SideId MATCH_SIDE = new SideId("a");
    private static final int SECOND_YARD = 1_024;

    private final FakeShipWorld world = FakeShipWorld.withOnePlateShip();
    private final ShipKey ship = world.directory().activeShips().iterator().next().ship();
    private final ShipHandle handle = world.handleOf(ship);
    private final FakeAutomation automation = new FakeAutomation();
    private final Set<ShipKey> matchShips = new HashSet<>();
    private final Set<ShipKey> inactive = new HashSet<>();
    private boolean computerUp = true;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationGateway gateway;
    private ConsoleClaims claims;
    private ShipComputerSeats seats;
    private StationDescriptor computer;
    private StationDescriptor helm;

    private void compose() {
        StationRegistry registry = new StationRegistry();
        protocol = new StationProtocol(registry, StationPolicy.standard(), StationPermissions.standard(),
                world.proximity());
        for (ShipHandle active : world.directory().activeShips()) {
            protocol.observe(active);
        }
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            if (!kind.equals(StationCommandKinds.COMMAND_CLAIM_CONSOLE)) {
                bus.register(applies(kind));
            }
        }
        claims = ConsoleClaims.composeOn(protocol, bus, ConsoleClaims.FlightHandover.NONE, matches(),
                key -> computerUp);
        bus.start();
        gateway = new StationGateway(registry, protocol, bus, world.locator(), world.state());
        gateway.useClaims(claims);
        gateway.useLeaseYield(automation);
        seats = new ShipComputerSeats(gateway, new ShipComputerSeats.Ports() {
            @Override
            public Optional<ShipHandle> active(ShipKey key) {
                return inactive.contains(key) ? Optional.empty() : Optional.of(world.handleOf(key));
            }

            @Override
            public boolean computerOperational(ShipKey key) {
                return computerUp;
            }
        });
        computer = bind(ship, COMPUTER_CELL, StationRoles.COMPUTER, ControlSharing.SHARED);
        helm = bind(ship, HELM_CELL, StationRoles.HELM, ControlSharing.EXCLUSIVE);
    }

    @Test
    @DisplayName("a ship's seat is a SERVER session at her Computer Station under her own actor, with role and lease")
    void opensASeat() {
        compose();
        ShipComputerSeats.Opened opened = seats.open(ship, now());
        assertEquals(ShipComputerSeats.Outcome.OPEN, opened.outcome());
        ShipComputerSeats.Seat seat = opened.seat().orElseThrow();
        assertEquals(computer.id(), seat.station());
        assertEquals(ShipComputerSeats.actorOf(ship), seat.actor());
        assertEquals(StationAccessMode.SERVER, gateway.session(seat.session()).orElseThrow().access());
        assertEquals(StationRoles.COMPUTER, gateway.session(seat.session()).orElseThrow().role());
        assertTrue(gateway.leaseOf(seat.session()).isPresent());
        assertEquals(seat, seats.open(ship, now()).seat().orElseThrow(), "asking again answers the same seat");
        assertTrue(seats.ownsSession(seat.session()));
        assertTrue(seats.ownsActor(seat.actor()));
        assertEquals(1, seats.size());

        assertEquals(StationFaultCode.NO_PERMISSION, refusal(throttle()),
                "the seat holds nothing the Computer Station does not: no FLIGHT of its own");
    }

    @Test
    @DisplayName("no seat with her computer down, with no Computer Station, or when she is not in the active set")
    void refusals() {
        compose();
        computerUp = false;
        assertEquals(ShipComputerSeats.Outcome.COMPUTER_OFFLINE, seats.open(ship, now()).outcome());
        computerUp = true;
        inactive.add(ship);
        assertEquals(ShipComputerSeats.Outcome.NOT_ACTIVE, seats.open(ship, now()).outcome());
        inactive.clear();
        gateway.unbindStation(computer.id(), now());
        assertEquals(ShipComputerSeats.Outcome.NO_STATION, seats.open(ship, now()).outcome());
        assertTrue(seats.submit(ship, StationCommandKinds.VIEWSCREEN_REQUEST_VIEW, CommandTarget.NONE,
                viewerPayload(), now()).isEmpty(), "nothing is submitted without a seat");
        assertEquals(0, seats.size());
    }

    @Test
    @DisplayName("the computer takes the unattended Helm, flies, and the helmsman who sits down has it back at once")
    void claimsAndTheCrew() {
        compose();
        assertEquals(CommandStatus.APPLIED, run(claimHelm()).status());
        assertEquals(CommandStatus.APPLIED, run(throttle()).status(), "the claim admits the computer's flight");
        assertEquals(ComputerConsoles.State.YOURS, stateOf(StationRoles.HELM));

        world.placeActor(ship, HELMSMAN, HELM_CELL);
        SessionKey helmsman = PhysicalStationHost.sessionKeyOf(HELMSMAN);
        gateway.openSession(helmsman, HELMSMAN, handle, helm.id(), StationAccessMode.PHYSICAL, now()).orElseThrow();
        gateway.acquire(helmsman, now()).orElseThrow();
        assertFalse(claims.claimsOn(ship).stream().anyMatch(claim -> claim.domain() == CommandDomain.FLIGHT),
                "the helmsman's lease returned the computer's claim");
        assertEquals(ComputerConsoles.State.CREWED, stateOf(StationRoles.HELM));
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(throttle()), "and the computer flies no more");
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claimHelm()), "nor takes it back from the crew");
    }

    @Test
    @DisplayName("an order outlives everybody: twenty seconds with no player at all, the claim and lease still stand")
    void outlivesItsSpeaker() {
        compose();
        assertEquals(CommandStatus.APPLIED, run(claimHelm()).status());
        SessionKey session = seats.seatOf(ship).orElseThrow().session();
        for (int i = 0; i < 400; i++) {
            world.advanceTick();
            seats.tick(now());
            protocol.expire(now());
        }
        assertEquals(1, seats.size());
        assertTrue(gateway.leaseOf(session).isPresent(), "the lease is renewed by the server, not by a player");
        assertTrue(claims.claimsOn(ship).stream().anyMatch(claim -> claim.domain() == CommandDomain.FLIGHT
                && claim.holder().equals(session)), "and the Helm is still the computer's");
    }

    @Test
    @DisplayName("automation keeps its console unless an order needs it; then it stands down as for a key press")
    void automationOnlyOnOrder() {
        compose();
        SessionKey seat = seats.open(ship, now()).seat().orElseThrow().session();
        automation.seatAt(helm.id());
        assertEquals(ComputerConsoles.State.AUTOMATION, stateOf(StationRoles.HELM));
        assertEquals(StationFaultCode.DOMAIN_CLAIMED, refusal(claimHelm()), "automation is respected by default");
        assertTrue(automation.seated());

        assertEquals(1, gateway.yieldRoleTo(seat, StationRoles.HELM, now()));
        assertFalse(automation.seated());
        assertEquals(CommandStatus.APPLIED, run(claimHelm()).status());
        assertEquals(ComputerConsoles.State.YOURS, stateOf(StationRoles.HELM));
    }

    @Test
    @DisplayName("her computer going down closes the seat and returns every console; a match ship is never claimed")
    void computerDownAndMatches() {
        compose();
        assertEquals(CommandStatus.APPLIED, run(claimHelm()).status());
        computerUp = false;
        claims.returnYieldingUnless(key -> computerUp, now());
        tickPastWatch();
        assertEquals(0, seats.size());
        assertTrue(claims.claimsOn(ship).isEmpty(), "nothing the computer held outlives it");
        computerUp = true;

        matchShips.add(ship);
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(claimHelm()), "no claims on a match ship");
    }

    @Test
    @DisplayName("a seat that holds nothing closes after it has been idle; one that holds a console is kept")
    void idleSeatsClose() {
        compose();
        List<ShipComputerSeats.Seat> ended = new ArrayList<>();
        seats.onEnded(ended::add);
        seats.open(ship, now());
        advance(ShipComputerSeats.IDLE_TICKS + ShipComputerSeats.WATCH_INTERVAL_TICKS);
        assertEquals(0, seats.size(), "idle and holding nothing");
        assertEquals(1, ended.size(), "and the stores keyed by it are told");

        assertEquals(CommandStatus.APPLIED, run(claimHelm()).status());
        advance(ShipComputerSeats.IDLE_TICKS + ShipComputerSeats.WATCH_INTERVAL_TICKS);
        assertEquals(1, seats.size(), "a seat holding a console keeps it however long it is unused");
    }

    @Test
    @DisplayName("two ships have two computers: different actors, different seats, and claims that never cross")
    void twoShipsTwoComputers() {
        ShipKey other = secondShip();
        compose();
        bind(other, offset(COMPUTER_CELL), StationRoles.COMPUTER, ControlSharing.SHARED);
        StationDescriptor otherHelm = bind(other, offset(HELM_CELL), StationRoles.HELM, ControlSharing.EXCLUSIVE);
        ShipComputerSeats.Seat first = seats.open(ship, now()).seat().orElseThrow();
        ShipComputerSeats.Seat second = seats.open(other, now()).seat().orElseThrow();
        assertNotEquals(first.actor(), second.actor());
        assertNotEquals(first.session(), second.session());
        assertEquals(2, seats.size());

        assertEquals(CommandStatus.APPLIED, run(claimHelm()).status());
        assertTrue(claims.claimsOn(other).isEmpty(), "taking one ship's Helm takes nothing on the other");
        assertEquals(StationFaultCode.NO_PERMISSION, refusal(seats.submit(other, StationCommandKinds.HELM_SET_THROTTLE,
                CommandTarget.NONE, new CommandPayload.HelmThrottlePayload(500, false), now())),
                "and the other ship's computer cannot fly with it");
        assertNotEquals(otherHelm.id(), helm.id());
    }

    // ------------------------------------------------------------------ helpers

    private Optional<CommandAcknowledgement> claimHelm() {
        return seats.submit(ship, StationCommandKinds.COMMAND_CLAIM_CONSOLE, CommandTarget.NONE,
                new CommandPayload.ConsoleClaimPayload(StationRoles.HELM, true), now());
    }

    private Optional<CommandAcknowledgement> throttle() {
        return seats.submit(ship, StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                new CommandPayload.HelmThrottlePayload(500, false), now());
    }

    private ComputerConsoles.State stateOf(StationRole role) {
        SessionKey seat = seats.seatOf(ship).orElseThrow().session();
        return new ComputerConsoles(gateway).of(seat).stream().filter(console -> console.role().equals(role))
                .findFirst().orElseThrow().state();
    }

    private void tickPastWatch() {
        advance(ShipComputerSeats.WATCH_INTERVAL_TICKS + 1);
    }

    private void advance(long ticks) {
        for (long i = 0; i < ticks; i++) {
            world.advanceTick();
            seats.tick(now());
            protocol.expire(now());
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

    private StationDescriptor bind(ShipKey on, BlockCell cell, StationRole role, ControlSharing sharing) {
        return gateway.bindPlacedStation(PlacedBlock.host(world.frameOf(on).dimension(), cell),
                role, sharing, now()).station()
                .orElseThrow();
    }

    /** A second plate in a shipyard claim of her own, as Valkyrien Skies gives every ship. */
    private ShipKey secondShip() {
        Map<BlockCell, BlockTypeId> plate = new LinkedHashMap<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                plate.put(offset(new BlockCell(x, 8, z)), FakeShipWorld.STONE);
            }
        }
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(SECOND_YARD + 8, 8, 8),
                new WorldPoint(1400, 70, 2000), Rotation.ofAxisAngle(0, 1, 0, 0), 1.0);
        return world.addShip(frame, new MassProperties(122_500.0, new ModelPoint(SECOND_YARD + 8, 6.5, 8)), plate);
    }

    private static BlockCell offset(BlockCell cell) {
        return new BlockCell(cell.x() + SECOND_YARD, cell.y(), cell.z());
    }

    private TickStamp now() {
        return world.tick();
    }

    private MatchSides matches() {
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
