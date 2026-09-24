package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Server-authoritative signal states a viewscreen is allowed to publish. */
class ViewscreenStateResolverTest {

    private static final ComponentHealth INTACT = new ComponentHealth(100, 100);

    @Test
    @DisplayName("a missing, destroyed, or inoperative linked camera is no signal")
    void unavailableCameraIsNoSignal() {
        assertEquals(ViewscreenSignalState.NO_SIGNAL,
                ViewscreenStateResolver.resolve(Optional.empty(), true));
        assertEquals(ViewscreenSignalState.NO_SIGNAL,
                ViewscreenStateResolver.resolve(Optional.of(camera(0, ComponentOperatingState.DESTROYED)), true));
        assertEquals(ViewscreenSignalState.NO_SIGNAL,
                ViewscreenStateResolver.resolve(Optional.of(camera(75, ComponentOperatingState.INOPERATIVE)), true));
    }

    @Test
    @DisplayName("a healthy linked camera with no served allocation is unpowered")
    void unservedCameraIsUnpowered() {
        assertEquals(ViewscreenSignalState.UNPOWERED,
                ViewscreenStateResolver.resolve(
                        Optional.of(camera(INTACT.current(), ComponentOperatingState.OPERATIONAL)), false));
    }

    @Test
    @DisplayName("damage below the camera threshold is degraded only after power is served")
    void damagedCameraIsDegraded() {
        assertEquals(ViewscreenSignalState.DEGRADED,
                ViewscreenStateResolver.resolve(Optional.of(camera(49, ComponentOperatingState.DEGRADED)), true));
        assertEquals(ViewscreenSignalState.UNPOWERED,
                ViewscreenStateResolver.resolve(Optional.of(camera(49, ComponentOperatingState.DEGRADED)), false));
    }

    @Test
    @DisplayName("an intact served camera is live")
    void intactPoweredCameraIsLive() {
        assertEquals(ViewscreenSignalState.LIVE,
                ViewscreenStateResolver.resolve(
                        Optional.of(camera(INTACT.current(), ComponentOperatingState.OPERATIONAL)), true));
    }

    private static ComponentRecord camera(int health, ComponentOperatingState state) {
        return new ComponentRecord(
                new ComponentKey(1),
                new ShipKey(1),
                HullCameraTypes.HULL_CAMERA,
                ComponentOrigin.PHYSICAL,
                new ComponentPlacement(new BlockCell(2, 3, 4), new ModelVector(0, 0, 1)),
                new ComponentHealth(health, INTACT.maximum()),
                state,
                new ComponentRevision(1),
                Optional.empty(),
                new TickStamp(1),
                ComponentCause.FIXTURE);
    }
}
