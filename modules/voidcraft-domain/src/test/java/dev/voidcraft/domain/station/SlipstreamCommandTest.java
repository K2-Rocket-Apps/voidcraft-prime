package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpCommands;
import dev.voidcraft.domain.warp.WarpMachine;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDisposition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187: SLIPSTREAM is a Helm order of its own, {@code voidcraft:nav.slipstream}, under the Helm's lease, as
 * INTERCEPT is. It names a field or a wake by the handle her own scanner picture showed and the side she breaks in on,
 * or calls the chase off; the runtime decides both, and every refusal reaches the crew in its own words.
 */
class SlipstreamCommandTest {

    private static final ShipKey SHIP = new ShipKey(41L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final SessionKey SESSION = new SessionKey(41L, 1L);
    private static final ActorKey ACTOR = new ActorKey(41L);
    private static final StationId STATION = new StationId(41L);
    private static final TickStamp TICK = new TickStamp(41L);

    private static AdmittedCommand admitted(CommandPayload payload) {
        StationSession session = new StationSession(SESSION, ACTOR, SHIP, STATION, StationRoles.HELM,
                StationAccessMode.PHYSICAL, SessionState.OPEN, 1L, TICK.tick());
        ControlLease lease = new ControlLease(1L, SHIP, STATION, StationRoles.HELM, SESSION, ACTOR,
                ControlSharing.EXCLUSIVE, 1L, 100L);
        CommandEnvelope envelope = new CommandEnvelope(SESSION, 1L, StationCommandKinds.NAV_SLIPSTREAM, HANDLE,
                STATION, new CommandTarget.None(), payload);
        return new AdmittedCommand(envelope, session, lease, TICK);
    }

    @Test
    void itIsAHelmNavigationActionAppendedAfterIntercept() {
        assertEquals("voidcraft:nav.slipstream", StationCommandKinds.NAV_SLIPSTREAM.toString());
        assertEquals(CommandDomain.NAVIGATION, StationCommandKinds.NAV_SLIPSTREAM.domain());
        assertEquals(CommandDisposition.ACTION, StationCommandKinds.NAV_SLIPSTREAM.disposition());
        List<?> registered = StationCommandKinds.registered();
        assertEquals(StationCommandKinds.NAV_SLIPSTREAM, registered.get(registered.size() - 1),
                "appended, so no saved or sent kind moves");
        assertEquals(StationCommandKinds.NAV_INTERCEPT, registered.get(registered.size() - 2));
    }

    @Test
    void itAcceptsAChaseOrItsCancelOnlyOnTheShipItself() {
        SlipstreamCommandHandler handler = new SlipstreamCommandHandler(Optional::empty);
        assertEquals(StationCommandKinds.NAV_SLIPSTREAM, handler.kind());
        assertTrue(handler.accepts(new CommandPayload.SlipstreamPayload(3, 0), new CommandTarget.None()));
        assertTrue(handler.accepts(new CommandPayload.SlipstreamCancelPayload(), new CommandTarget.None()));
        assertFalse(handler.accepts(new CommandPayload.InterceptPayload(3), new CommandTarget.None()));
        assertFalse(handler.accepts(new CommandPayload.SlipstreamPayload(3, 1),
                new CommandTarget.OnShip(new ShipKey(2))));
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.SlipstreamPayload(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.SlipstreamPayload(1, 3));
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.SlipstreamPayload(1, -1));
    }

    @Test
    void theSideIsSentByTheOrderTheBubbleNamesIt() {
        assertEquals(List.of("BEHIND", "ABOVE", "BELOW"), java.util.Arrays.stream(BubbleSlots.Side.values())
                .map(Enum::name).toList(), "the payload's side is this ordinal: appended only");
        assertEquals(BubbleSlots.Side.BELOW, SlipstreamCommandHandler.sideOf(new CommandPayload.SlipstreamPayload(
                4, 2)));
    }

    @Test
    void theRuntimeDecidesBothAndItsWordsBecomeAFault() {
        List<String> asked = new ArrayList<>();
        WarpCommands runtime = new WarpCommands() {
            @Override
            public Warp.Refusal command(ShipHandle ship, Warp.Intent intent, WarpMachine.Actor actor, TickStamp tick) {
                throw new AssertionError("SLIPSTREAM is not an ordinary warp order");
            }

            @Override
            public Warp.Refusal slipstream(ShipHandle ship, int handle, BubbleSlots.Side side,
                    WarpMachine.Actor actor, TickStamp tick) {
                asked.add(handle + " " + side);
                assertEquals(WarpMachine.Actor.HELM, actor);
                return handle == 1 ? Warp.Refusal.NONE : Warp.Refusal.LANE_NOT_READ;
            }

            @Override
            public Warp.Refusal cancelSlipstream(ShipHandle ship, WarpMachine.Actor actor, TickStamp tick) {
                asked.add("cancel");
                return Warp.Refusal.TOO_LATE;
            }
        };
        SlipstreamCommandHandler handler = new SlipstreamCommandHandler(() -> Optional.of(runtime));
        assertEquals(Optional.empty(), handler.apply(admitted(new CommandPayload.SlipstreamPayload(1, 1))));
        Optional<StationFault> refused = handler.apply(admitted(new CommandPayload.SlipstreamPayload(2, 0)));
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, refused.orElseThrow().code());
        Optional<StationFault> late = handler.apply(admitted(new CommandPayload.SlipstreamCancelPayload()));
        assertEquals(WarpCommandHandler.codeOf(Warp.Refusal.TOO_LATE), late.orElseThrow().code());
        assertEquals(List.of("1 ABOVE", "2 BEHIND", "cancel"), asked);
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, new SlipstreamCommandHandler(Optional::empty)
                .apply(admitted(new CommandPayload.SlipstreamCancelPayload())).orElseThrow().code(), "no runtime");
    }

    @Test
    void aSeatOrdersOnlyItsOwnShip() {
        StationSession session = new StationSession(SESSION, ACTOR, new ShipKey(99L), STATION, StationRoles.HELM,
                StationAccessMode.PHYSICAL, SessionState.OPEN, 1L, TICK.tick());
        ControlLease lease = new ControlLease(1L, new ShipKey(99L), STATION, StationRoles.HELM, SESSION, ACTOR,
                ControlSharing.EXCLUSIVE, 1L, 100L);
        CommandEnvelope envelope = new CommandEnvelope(SESSION, 1L, StationCommandKinds.NAV_SLIPSTREAM, HANDLE,
                STATION, new CommandTarget.None(), new CommandPayload.SlipstreamPayload(1, 0));
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, new SlipstreamCommandHandler(Optional::empty)
                .resolveTarget(new AdmittedCommand(envelope, session, lease, TICK)).orElseThrow().code());
    }
}
