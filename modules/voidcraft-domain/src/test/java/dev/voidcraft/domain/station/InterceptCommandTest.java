package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * ADR-0186 (the master plan's B5): INTERCEPT is a Helm order of its own, {@code voidcraft:nav.intercept}, under the
 * Helm's lease. It names a field by the handle her own scanner picture showed; the runtime decides it, and every
 * refusal reaches the crew in its own words.
 */
class InterceptCommandTest {

    private static final ShipKey SHIP = new ShipKey(40L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final SessionKey SESSION = new SessionKey(40L, 1L);
    private static final ActorKey ACTOR = new ActorKey(40L);
    private static final StationId STATION = new StationId(40L);
    private static final TickStamp TICK = new TickStamp(40L);

    private static AdmittedCommand admitted(CommandPayload payload) {
        StationSession session = new StationSession(SESSION, ACTOR, SHIP, STATION, StationRoles.HELM,
                StationAccessMode.PHYSICAL, SessionState.OPEN, 1L, TICK.tick());
        ControlLease lease = new ControlLease(1L, SHIP, STATION, StationRoles.HELM, SESSION, ACTOR,
                ControlSharing.EXCLUSIVE, 1L, 100L);
        CommandEnvelope envelope = new CommandEnvelope(SESSION, 1L, StationCommandKinds.NAV_INTERCEPT, HANDLE, STATION,
                new CommandTarget.None(), payload);
        return new AdmittedCommand(envelope, session, lease, TICK);
    }

    @Test
    void itIsAHelmNavigationActionAppendedInItsTurn() {
        assertEquals("voidcraft:nav.intercept", StationCommandKinds.NAV_INTERCEPT.toString());
        assertEquals(CommandDomain.NAVIGATION, StationCommandKinds.NAV_INTERCEPT.domain());
        assertEquals(CommandDisposition.ACTION, StationCommandKinds.NAV_INTERCEPT.disposition());
        List<?> registered = StationCommandKinds.registered();
        assertEquals(registered.indexOf(StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK) + 1,
                registered.indexOf(StationCommandKinds.NAV_INTERCEPT), "appended, so no saved or sent kind moves");
    }

    @Test
    void itAcceptsOnlyAHandleOnTheShipItself() {
        InterceptCommandHandler handler = new InterceptCommandHandler(Optional::empty);
        assertEquals(StationCommandKinds.NAV_INTERCEPT, handler.kind());
        assertTrue(handler.accepts(new CommandPayload.InterceptPayload(3), new CommandTarget.None()));
        assertFalse(handler.accepts(new CommandPayload.WarpPayload(Warp.Intent.ARM), new CommandTarget.None()));
        assertFalse(handler.accepts(new CommandPayload.InterceptPayload(3), new CommandTarget.OnShip(new ShipKey(2))));
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.InterceptPayload(0));
    }

    @Test
    void theRuntimeDecidesAndItsWordsBecomeAFault() {
        List<Integer> asked = new ArrayList<>();
        WarpCommands runtime = new WarpCommands() {
            @Override
            public Warp.Refusal command(ShipHandle ship, Warp.Intent intent, WarpMachine.Actor actor, TickStamp tick) {
                throw new AssertionError("INTERCEPT is not an ordinary warp order");
            }

            @Override
            public Warp.Refusal intercept(ShipHandle ship, int handle, WarpMachine.Actor actor, TickStamp tick) {
                asked.add(handle);
                assertEquals(WarpMachine.Actor.HELM, actor);
                return handle == 1 ? Warp.Refusal.NONE : Warp.Refusal.LANE_NOT_READ;
            }
        };
        InterceptCommandHandler handler = new InterceptCommandHandler(() -> Optional.of(runtime));
        assertEquals(Optional.empty(), handler.apply(admitted(new CommandPayload.InterceptPayload(1))));
        Optional<StationFault> refused = handler.apply(admitted(new CommandPayload.InterceptPayload(2)));
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, refused.orElseThrow().code());
        assertEquals(List.of(1, 2), asked);
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, new InterceptCommandHandler(Optional::empty)
                .apply(admitted(new CommandPayload.InterceptPayload(1))).orElseThrow().code(), "no runtime");
    }

    @Test
    void aRuntimeThatKnowsNoInterceptSaysSo() {
        WarpCommands old = (ship, intent, actor, tick) -> Warp.Refusal.NONE;
        assertEquals(Warp.Refusal.UNAVAILABLE, old.intercept(HANDLE, 1, WarpMachine.Actor.HELM, TICK));
    }

    @Test
    void eachInterceptRefusalHasItsFault() {
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, WarpCommandHandler.codeOf(Warp.Refusal.NO_WARP_READING));
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, WarpCommandHandler.codeOf(Warp.Refusal.LANE_NOT_READ));
        assertEquals(StationFaultCode.WRONG_CONTEXT, WarpCommandHandler.codeOf(Warp.Refusal.ALREADY_THERE));
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                WarpCommandHandler.codeOf(Warp.Refusal.NO_INTERCEPT_ROUTE));
    }
}
