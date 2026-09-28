package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.viewscreen.ViewerOrigin;
import dev.voidcraft.domain.viewscreen.ViewerSelectionBook;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandAcknowledgement;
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
import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerView;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0078 D3: the ship's main viewer changes only when a seated officer holding a bridge station's
 * lease presses a control. The press travels the station pipeline like any other command, so every
 * stage's refusal applies, and nothing a client sends directly can change it.
 */
class ViewerRequestStationPathTest {

    private static final ActorKey VIEWER_OFFICER = new ActorKey(81);
    private static final ActorKey CAPTAIN = new ActorKey(82);
    private static final ActorKey STRANGER = new ActorKey(83);
    private static final SessionKey VIEWER_SESSION = new SessionKey(810, 1);
    private static final SessionKey CAPTAIN_SESSION = new SessionKey(820, 1);
    private static final SessionKey STRANGER_SESSION = new SessionKey(830, 1);
    private static final BlockCell VIEWER_CELL = new BlockCell(0, 0, 0);
    private static final BlockCell CAPTAIN_CELL = new BlockCell(1, 0, 0);
    private static final BlockCell CARGO_CELL = new BlockCell(2, 0, 0);
    private static final StationRole CARGO_MASTER = StationRole.parse("shipyard:cargo_master");

    private final ShipKey ship = new ShipKey(1);
    private ViewerSelectionBook selections;
    private StationRegistry stations;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationDescriptor viewer;
    private StationDescriptor captain;
    private StationDescriptor cargo;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        selections = new ViewerSelectionBook();
        StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
        stations = new StationRegistry();
        // A role this module has never heard of, given a lease-holding station and no viewer domain.
        StationPermissions permissions = StationPermissions.standard()
                .with(CARGO_MASTER, java.util.Set.of(dev.voidcraft.model.station.CommandDomain.POWER));
        protocol = new StationProtocol(stations, StationPolicy.standard(), permissions, crew);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        bus.register(new ViewerRequestHandler(selections));
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            if (!kind.equals(StationCommandKinds.VIEWSCREEN_REQUEST_VIEW)) {
                bus.register(StationTestSupport.unexercised(kind));
            }
        }
        bus.start();
        protocol.observe(handle());
        viewer = stations.bind(ship, StationRoles.VIEWSCREEN, VIEWER_CELL, ControlSharing.SHARED, stamp());
        captain = stations.bind(ship, StationRoles.CAPTAIN, CAPTAIN_CELL, ControlSharing.EXCLUSIVE, stamp());
        cargo = stations.bind(ship, CARGO_MASTER, CARGO_CELL, ControlSharing.SHARED, stamp());
        crew.place(VIEWER_OFFICER, VIEWER_CELL);
        crew.place(CAPTAIN, CAPTAIN_CELL);
        crew.place(STRANGER, CARGO_CELL);
    }

    @Test
    @DisplayName("a seated lease holder at the viewer console changes the ship's one view, zoom and tracking")
    void aLeaseHolderChangesTheView() {
        seat(VIEWER_SESSION, VIEWER_OFFICER, viewer);
        protocol.acquire(VIEWER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(envelope(VIEWER_SESSION, 1L, viewer, ViewerRequest.SHOW_AFT), now);
        bus.submit(envelope(VIEWER_SESSION, 2L, viewer, ViewerRequest.ZOOM_IN), now);
        bus.submit(envelope(VIEWER_SESSION, 3L, viewer, ViewerRequest.ZOOM_IN), now);
        bus.submit(envelope(VIEWER_SESSION, 4L, viewer, ViewerRequest.TRACK_ON), now);

        List<CommandStatus> statuses = bus.drain(now).stream().map(CommandAcknowledgement::status).toList();

        assertEquals(List.of(CommandStatus.APPLIED, CommandStatus.APPLIED, CommandStatus.APPLIED,
                CommandStatus.APPLIED), statuses, "two zoom steps in one tick are two steps, not one");
        assertEquals(new ViewerSelection(Optional.of(ViewerView.AFT), true, 4), selections.selection(ship));
    }

    @Test
    @DisplayName("any bridge role's lease holder may use the viewer's controls: the Captain's Viewer page")
    void theCaptainMayChangeTheView() {
        seat(CAPTAIN_SESSION, CAPTAIN, captain);
        protocol.acquire(CAPTAIN_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(envelope(CAPTAIN_SESSION, 1L, captain, ViewerRequest.SHOW_CHASE), now);

        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        assertEquals(Optional.of(ViewerView.CHASE), selections.selection(ship).view());
    }

    @Test
    @DisplayName("a seated officer without the lease is refused, and the view does not change")
    void withoutTheLeaseThePressIsRefused() {
        seat(VIEWER_SESSION, VIEWER_OFFICER, viewer);
        TickStamp now = stamp();
        bus.submit(envelope(VIEWER_SESSION, 1L, viewer, ViewerRequest.SHOW_PORT), now);

        assertEquals(StationFaultCode.NO_CONTROL_LEASE, bus.drain(now).get(0).reason().orElseThrow());
        assertEquals(ViewerSelection.DEFAULT, selections.selection(ship));
    }

    @Test
    @DisplayName("a session nobody opened is refused before anything is consulted")
    void anUnseatedSessionIsRefused() {
        CommandAcknowledgement refused = bus.submit(
                envelope(new SessionKey(999L, 1L), 1L, viewer, ViewerRequest.SHOW_DOWN), stamp());

        assertEquals(CommandStatus.REJECTED, refused.status());
        assertEquals(StationFaultCode.NOT_AUTHENTICATED, refused.reason().orElseThrow());
        assertEquals(ViewerSelection.DEFAULT, selections.selection(ship));
    }

    @Test
    @DisplayName("a role that does not hold the viewer's domain is refused even with its own lease")
    void aRoleWithoutTheDomainIsRefused() {
        seat(STRANGER_SESSION, STRANGER, cargo);
        protocol.acquire(STRANGER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(envelope(STRANGER_SESSION, 1L, cargo, ViewerRequest.SHOW_UP), now);

        assertEquals(StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
        assertEquals(ViewerSelection.DEFAULT, selections.selection(ship));
    }

    @Test
    @DisplayName("a request with another payload or a target is malformed")
    void malformedRequestsAreRefused() {
        seat(VIEWER_SESSION, VIEWER_OFFICER, viewer);
        protocol.acquire(VIEWER_SESSION, stamp()).orElseThrow();
        CommandEnvelope wrongPayload = new CommandEnvelope(VIEWER_SESSION, 1L,
                StationCommandKinds.VIEWSCREEN_REQUEST_VIEW, handle(), viewer.id(), CommandTarget.NONE,
                new CommandPayload.BreakerPayload(true));
        CommandEnvelope wrongTarget = new CommandEnvelope(VIEWER_SESSION, 2L,
                StationCommandKinds.VIEWSCREEN_REQUEST_VIEW, handle(), viewer.id(),
                new CommandTarget.OnComponent(new dev.voidcraft.model.component.ComponentKey(5)),
                new CommandPayload.ViewerRequestPayload(ViewerRequest.SHOW_AFT));

        assertEquals(StationFaultCode.MALFORMED, bus.submit(wrongPayload, stamp()).reason().orElseThrow());
        assertEquals(StationFaultCode.MALFORMED, bus.submit(wrongTarget, stamp()).reason().orElseThrow());
        assertEquals(ViewerSelection.DEFAULT, selections.selection(ship));
    }

    @Test
    @DisplayName("a client-origin change is refused by the selection itself, whatever it names")
    void aClientOriginIsRefused() {
        assertTrue(selections.request(ViewerOrigin.CLIENT, ship, ViewerRequest.SHOW_AFT).isEmpty());
        assertFalse(selections.restore(ViewerOrigin.CLIENT, ship,
                new ViewerSelection(Optional.of(ViewerView.AFT), true, 8)));
        assertEquals(ViewerSelection.DEFAULT, selections.selection(ship));
        assertTrue(selections.explicit(ship).isEmpty());
    }

    private void seat(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(key, actor, handle(), station.id(), StationAccessMode.PHYSICAL, stamp()).orElseThrow();
    }

    private CommandEnvelope envelope(SessionKey session, long sequence, StationDescriptor station,
            ViewerRequest request) {
        return new CommandEnvelope(session, sequence, StationCommandKinds.VIEWSCREEN_REQUEST_VIEW, handle(),
                station.id(), CommandTarget.NONE, new CommandPayload.ViewerRequestPayload(request));
    }

    private ShipHandle handle() {
        return new ShipHandle(ship, ShipEpoch.INITIAL);
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
