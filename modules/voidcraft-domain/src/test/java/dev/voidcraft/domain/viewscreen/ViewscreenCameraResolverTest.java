package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Same-ship camera linking and damage states stay in the server domain. */
class ViewscreenCameraResolverTest {

    private static final ShipKey SCREEN_SHIP = new ShipKey(1);
    private static final ShipKey OTHER_SHIP = new ShipKey(2);
    private ComponentRegistry registry;
    private ViewscreenCameraResolver resolver;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        HullCameraTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        resolver = new ViewscreenCameraResolver(registry, HullCameraPowerPort.ALWAYS_POWERED);
    }

    @Test
    @DisplayName("first bind chooses a same-ship camera and a foreign key cannot cross-link")
    void cameraLinkIsSameShipOnly() {
        ComponentRecord local = register(SCREEN_SHIP, new BlockCell(3, 0, 0));
        ComponentRecord foreign = register(OTHER_SHIP, new BlockCell(0, 0, 0));

        var selected = resolver.status(SCREEN_SHIP, new BlockCell(0, 0, 0), 0L);
        var rejected = resolver.status(SCREEN_SHIP, new BlockCell(0, 0, 0), foreign.key().value());

        assertEquals(ViewscreenSignalState.LIVE, selected.signal());
        assertEquals(local.key().value(), selected.camera().orElseThrow().componentKey());
        assertEquals(ViewscreenSignalState.NO_SIGNAL, rejected.signal());
        assertFalse(rejected.camera().isPresent());
    }

    @Test
    @DisplayName("unbound tiles choose the same stable camera instead of a nearest camera per tile")
    void firstBindUsesStableSameShipCameraKey() {
        ComponentRecord first = register(SCREEN_SHIP, new BlockCell(40, 0, 0));
        register(SCREEN_SHIP, new BlockCell(1, 0, 0));

        var leftTile = resolver.status(SCREEN_SHIP, new BlockCell(0, 0, 0), 0L);
        var rightTile = resolver.status(SCREEN_SHIP, new BlockCell(30, 0, 0), 0L);

        assertEquals(first.key().value(), leftTile.camera().orElseThrow().componentKey());
        assertEquals(first.key().value(), rightTile.camera().orElseThrow().componentKey());
    }

    @Test
    @DisplayName("a selected camera stays linked and reports no signal after destruction")
    void destroyedSelectedCameraDoesNotFallOverToAnotherCamera() {
        ComponentRecord selected = register(SCREEN_SHIP, new BlockCell(3, 0, 0));
        ComponentRecord replacement = register(SCREEN_SHIP, new BlockCell(4, 0, 0));
        registry.update(
                selected.key(),
                SCREEN_SHIP,
                selected.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                Optional.empty(),
                ComponentCause.DAMAGE,
                new TickStamp(2)).orElseThrow();

        var status = resolver.status(SCREEN_SHIP, new BlockCell(0, 0, 0), selected.key().value());

        assertEquals(ViewscreenSignalState.NO_SIGNAL, status.signal());
        assertTrue(status.camera().isPresent());
        assertEquals(selected.key().value(), status.camera().orElseThrow().componentKey());
        assertFalse(status.camera().orElseThrow().componentKey() == replacement.key().value());
    }

    @Test
    @DisplayName("a new panel skips a destroyed low-key camera but a persisted link stays failed")
    void firstBindSkipsDestroyedCamera() {
        ComponentRecord destroyed = register(SCREEN_SHIP, new BlockCell(3, 0, 0));
        ComponentRecord healthy = register(SCREEN_SHIP, new BlockCell(4, 0, 0));
        registry.update(
                destroyed.key(),
                SCREEN_SHIP,
                destroyed.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                Optional.empty(),
                ComponentCause.DAMAGE,
                new TickStamp(2)).orElseThrow();

        var firstBind = resolver.status(SCREEN_SHIP, new BlockCell(0, 0, 0), 0L);
        var retainedFailure = resolver.status(
                SCREEN_SHIP, new BlockCell(0, 0, 0), destroyed.key().value());

        assertEquals(healthy.key().value(), firstBind.camera().orElseThrow().componentKey());
        assertEquals(ViewscreenSignalState.NO_SIGNAL, retainedFailure.signal());
        assertEquals(destroyed.key().value(), retainedFailure.camera().orElseThrow().componentKey());
    }

    private ComponentRecord register(ShipKey ship, BlockCell cell) {
        return registry.register(
                ship,
                HullCameraTypes.HULL_CAMERA,
                new ComponentPlacement(cell, new ModelVector(0, 0, -1)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                new TickStamp(1)).orElseThrow();
    }
}
