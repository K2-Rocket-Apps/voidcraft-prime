package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #41, ADR-0169 D1: the Helm's planet transition command and its fault vocabulary. */
class PlanetTransitionHandlerTest {
    @Test
    void itTakesOnlyItsOwnPayloadAndFoldsEveryRefusalOntoAStationFault() {
        PlanetTransitionHandler handler = new PlanetTransitionHandler(Optional::empty);
        assertEquals(StationCommandKinds.NAV_PLANET_TRANSITION, handler.kind());
        assertTrue(StationCommandKinds.registered().contains(StationCommandKinds.NAV_PLANET_TRANSITION));
        var payload = new CommandPayload.PlanetTransitionPayload(Intent.ENTER_ORBIT,
                new CelestialKey("voidcraft", "sol/earth"), Optional.empty());
        assertTrue(handler.accepts(payload, CommandTarget.NONE));
        assertFalse(handler.accepts(new CommandPayload.NavTargetPayload(java.util.OptionalLong.empty()),
                CommandTarget.NONE));
        for (Refusal refusal : Refusal.values()) {
            if (refusal == Refusal.NONE) {
                assertThrows(IllegalArgumentException.class, () -> PlanetTransitionHandler.codeOf(refusal));
            } else {
                PlanetTransitionHandler.codeOf(refusal);
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.PlanetTransitionPayload(
                Intent.LEAVE_ORBIT, new CelestialKey("voidcraft", "sol/earth"), Optional.of(
                        new dev.voidcraft.model.planet.PlanetTransition.Target(
                                dev.voidcraft.model.planet.CubeFace.POS_Y, 0, 0))));
    }
}
