package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpMachine;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Refusal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #43, ADR-0171 D4: the three warp kinds, their domains and roles, and every refusal's station fault. */
class WarpCommandHandlerTest {

    @Test
    void eachKindIsItsRolesDomainAndActor() {
        assertEquals(CommandDomain.NAVIGATION, StationCommandKinds.WARP_HELM.domain());
        assertEquals(CommandDomain.POWER, StationCommandKinds.WARP_ENGINEERING.domain());
        assertEquals(CommandDomain.COMMAND, StationCommandKinds.WARP_COMMAND.domain());
        List<WarpCommandHandler> handlers = WarpCommandHandler.all(Optional::empty);
        assertEquals(List.of(StationCommandKinds.WARP_HELM, StationCommandKinds.WARP_ENGINEERING,
                StationCommandKinds.WARP_COMMAND), handlers.stream().map(WarpCommandHandler::kind).toList());
        assertTrue(StationCommandKinds.registered().containsAll(List.of(StationCommandKinds.WARP_HELM,
                StationCommandKinds.WARP_ENGINEERING, StationCommandKinds.WARP_COMMAND)));
        assertThrows(IllegalArgumentException.class, () -> new WarpCommandHandler(
                StationCommandKinds.NAV_SET_ROUTE, WarpMachine.Actor.HELM, Optional::empty));
    }

    @Test
    void itAcceptsOnlyAWarpOrderOnTheShipItself() {
        WarpCommandHandler helm = WarpCommandHandler.all(Optional::empty).get(0);
        assertTrue(helm.accepts(new CommandPayload.WarpPayload(Intent.ARM), new CommandTarget.None()));
        assertFalse(helm.accepts(new CommandPayload.WarpPayload(Intent.ARM),
                new CommandTarget.OnShip(new dev.voidcraft.model.ship.ShipKey(2))));
    }

    @Test
    void everyRefusalFoldsOntoAStationFaultAndNoneIsAnError() {
        for (Refusal refusal : Refusal.values()) {
            if (refusal == Refusal.NONE) {
                assertThrows(IllegalArgumentException.class, () -> WarpCommandHandler.codeOf(refusal));
            } else {
                assertTrue(WarpCommandHandler.codeOf(refusal) != null, refusal.name());
            }
        }
        assertEquals(StationFaultCode.NO_PERMISSION, WarpCommandHandler.codeOf(Refusal.NOT_AUTHORISED));
        assertEquals(StationFaultCode.SUPERSEDED, WarpCommandHandler.codeOf(Refusal.ROUTE_SUPERSEDED));
        assertEquals(StationFaultCode.LIFECYCLE_BUSY, WarpCommandHandler.codeOf(Refusal.BUSY));
    }
}
