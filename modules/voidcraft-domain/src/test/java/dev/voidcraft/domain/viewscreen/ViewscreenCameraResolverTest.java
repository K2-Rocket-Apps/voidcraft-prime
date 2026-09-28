package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerSector;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenFeed;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0078 D1/D4: a ship's viewer is resolved from its own cameras, filed by the sector each one's
 * authored axis points into, and nothing of another ship is ever consulted.
 */
class ViewscreenCameraResolverTest {

    private static final ShipKey SCREEN_SHIP = new ShipKey(1);
    private static final ShipKey OTHER_SHIP = new ShipKey(2);
    private ComponentRegistry registry;
    private final Set<ComponentKey> unpowered = new HashSet<>();
    private ViewscreenCameraResolver resolver;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        HullCameraTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        resolver = new ViewscreenCameraResolver(registry, (ship, camera) -> !unpowered.contains(camera));
    }

    @Test
    @DisplayName("every camera is filed under the sector its authored axis points into")
    void camerasAreFiledBySector() {
        for (BlockFacing facing : BlockFacing.values()) {
            register(SCREEN_SHIP, new BlockCell(facing.ordinal(), 0, 0), facing);
        }
        ViewscreenFeed feed = resolver.feed(SCREEN_SHIP, ViewerSelection.DEFAULT);
        for (ViewerSector sector : ViewerSector.values()) {
            assertEquals(ViewerSectorState.LIVE, feed.viewer().state(sector), sector.name());
            ViewscreenFeed shown = resolver.feed(SCREEN_SHIP, ViewerSelection.DEFAULT.apply(
                    ViewerRequest.show(ViewerView.of(sector))));
            assertEquals(ViewerView.of(sector), shown.viewer().view());
            assertEquals(sector, shown.camera().orElseThrow().sector(), "the camera shown looks " + sector);
            assertEquals(sector.facing(), shown.camera().orElseThrow().facing());
        }
    }

    @Test
    @DisplayName("a sector with no camera is absent and shows no signal; another ship's cameras never count")
    void absentSectorsAndForeignCameras() {
        register(SCREEN_SHIP, new BlockCell(0, 0, 0), BlockFacing.SOUTH);
        register(OTHER_SHIP, new BlockCell(0, 0, 0), BlockFacing.NORTH);
        ViewscreenFeed aft = resolver.feed(SCREEN_SHIP, ViewerSelection.DEFAULT.apply(ViewerRequest.SHOW_AFT));
        assertEquals(ViewerSectorState.ABSENT, aft.viewer().state(ViewerSector.AFT),
                "the other ship's aft camera is not this ship's");
        assertEquals(ViewscreenSignalState.NO_SIGNAL, aft.signal());
        assertTrue(aft.camera().isEmpty());
    }

    @Test
    @DisplayName("the default view is forward when there is a forward camera, else the lowest-keyed working one")
    void theDefaultView() {
        ComponentRecord aft = register(SCREEN_SHIP, new BlockCell(0, 0, 0), BlockFacing.NORTH);
        register(SCREEN_SHIP, new BlockCell(1, 0, 0), BlockFacing.UP);
        ViewscreenFeed feed = resolver.feed(SCREEN_SHIP, ViewerSelection.DEFAULT);
        assertEquals(ViewerView.AFT, feed.viewer().view(), "a hand-built ship's first camera still shows");
        assertFalse(feed.viewer().chosen());
        assertEquals(aft.key().value(), feed.camera().orElseThrow().componentKey());

        register(SCREEN_SHIP, new BlockCell(2, 0, 0), BlockFacing.SOUTH);
        assertEquals(ViewerView.FWD, resolver.feed(SCREEN_SHIP, ViewerSelection.DEFAULT).viewer().view());
        assertEquals(ViewerView.FWD, resolver.feed(new ShipKey(9), ViewerSelection.DEFAULT).viewer().view(),
                "a ship with no camera defaults forward, with no signal");
    }

    @Test
    @DisplayName("a sector shows its best camera: a destroyed one gives way to a working one looking the same way")
    void aSectorShowsItsBestCamera() {
        ComponentRecord first = register(SCREEN_SHIP, new BlockCell(0, 0, 0), BlockFacing.SOUTH);
        ComponentRecord second = register(SCREEN_SHIP, new BlockCell(1, 0, 0), BlockFacing.SOUTH);
        ViewerSelection forward = ViewerSelection.DEFAULT.apply(ViewerRequest.SHOW_FWD);
        assertEquals(first.key().value(), resolver.feed(SCREEN_SHIP, forward).camera().orElseThrow().componentKey(),
                "the lowest key breaks a tie, so every tile resolves the same camera");

        destroy(first);
        ViewscreenFeed feed = resolver.feed(SCREEN_SHIP, forward);
        assertEquals(second.key().value(), feed.camera().orElseThrow().componentKey());
        assertEquals(ViewscreenSignalState.LIVE, feed.signal());

        destroy(second);
        ViewscreenFeed lost = resolver.feed(SCREEN_SHIP, forward);
        assertEquals(ViewerSectorState.NO_SIGNAL, lost.viewer().state(ViewerSector.FWD));
        assertEquals(ViewscreenSignalState.NO_SIGNAL, lost.signal());
    }

    @Test
    @DisplayName("an unpowered camera's sector is unpowered, and the chase view is fed by the best camera aboard")
    void unpoweredSectorsAndTheChaseView() {
        ComponentRecord forward = register(SCREEN_SHIP, new BlockCell(0, 0, 0), BlockFacing.SOUTH);
        ComponentRecord port = register(SCREEN_SHIP, new BlockCell(1, 0, 0), BlockFacing.EAST);
        unpowered.add(forward.key());
        ViewerSelection chase = ViewerSelection.DEFAULT.apply(ViewerRequest.SHOW_CHASE);
        ViewscreenFeed feed = resolver.feed(SCREEN_SHIP, chase);
        assertEquals(ViewerSectorState.UNPOWERED, feed.viewer().state(ViewerSector.FWD));
        assertEquals(ViewerSectorState.LIVE, feed.viewer().state(ViewerSector.PORT));
        assertEquals(ViewscreenSignalState.LIVE, feed.signal(), "the port camera feeds the chase view");
        assertTrue(feed.camera().isEmpty(), "the chase view is not taken from a hull camera");

        unpowered.add(port.key());
        assertEquals(ViewscreenSignalState.UNPOWERED, resolver.feed(SCREEN_SHIP, chase).signal());
        assertEquals(ViewscreenSignalState.NO_SIGNAL, resolver.feed(new ShipKey(9), chase).signal(),
                "a ship with no camera has no chase view either");
    }

    @Test
    @DisplayName("the selection's tracking and zoom ride through to the viewer's status")
    void trackingAndZoomRideThrough() {
        register(SCREEN_SHIP, new BlockCell(0, 0, 0), BlockFacing.SOUTH);
        ViewerSelection selection = ViewerSelection.DEFAULT.apply(ViewerRequest.TRACK_ON)
                .apply(ViewerRequest.ZOOM_IN).apply(ViewerRequest.ZOOM_IN);
        ViewscreenFeed feed = resolver.feed(SCREEN_SHIP, selection);
        assertTrue(feed.viewer().track());
        assertEquals(4, feed.viewer().zoom());
        assertEquals(ViewerView.FWD, feed.viewer().view());
    }

    @Test
    @DisplayName("what a console is sent names no component: two ships fitted alike send the same words")
    void theViewerWordsNameNoComponent() {
        // The other ship's cameras are registered first and interleaved with spares, so every one of its
        // component keys differs from this ship's.
        for (int spare = 0; spare < 5; spare++) {
            register(OTHER_SHIP, new BlockCell(100 + spare, 0, 0), BlockFacing.UP);
        }
        for (BlockFacing facing : BlockFacing.values()) {
            register(OTHER_SHIP, new BlockCell(facing.ordinal(), 0, 0), facing);
            register(SCREEN_SHIP, new BlockCell(facing.ordinal(), 0, 0), facing);
        }
        for (ViewerRequest request : ViewerRequest.values()) {
            ViewerSelection selection = ViewerSelection.DEFAULT.apply(request);
            ViewscreenFeed mine = resolver.feed(SCREEN_SHIP, selection);
            ViewscreenFeed theirs = resolver.feed(OTHER_SHIP, selection);
            mine.camera().ifPresent(camera -> assertTrue(camera.componentKey()
                    != theirs.camera().orElseThrow().componentKey(), "the fixtures differ in their keys"));
            assertTrue(java.util.Arrays.equals(mine.viewer().words(), theirs.viewer().words()), request.name());
        }
    }

    private ComponentRecord register(ShipKey ship, BlockCell cell, BlockFacing facing) {
        return registry.register(
                ship,
                HullCameraTypes.HULL_CAMERA,
                new ComponentPlacement(cell, BlockFacingAxes.shipLocalAxis(facing)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                new TickStamp(1)).orElseThrow();
    }

    private void destroy(ComponentRecord camera) {
        ComponentRecord current = registry.get(camera.key(), SCREEN_SHIP).orElseThrow();
        registry.update(
                current.key(),
                SCREEN_SHIP,
                current.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                Optional.empty(),
                ComponentCause.DAMAGE,
                new TickStamp(2)).orElseThrow();
    }
}
