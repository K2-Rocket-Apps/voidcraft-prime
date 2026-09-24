package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenCameraStatus;
import java.util.Objects;
import java.util.Optional;

/**
 * Resolves a viewscreen link exclusively from authoritative, same-ship component state.
 *
 * <p>A first use selects the lowest same-ship camera key deterministically. This deliberately is
 * not nearest-tile selection: every tile in a newly formed rectangle must resolve the same first
 * link rather than choosing different cameras along the panel. Once a component key has been
 * persisted by a viewscreen, that exact component is the only valid link: its destruction is
 * {@code NO_SIGNAL}, not permission to silently show an unrelated camera.
 */
public final class ViewscreenCameraResolver {

    private final ComponentRegistry components;
    private final HullCameraPowerPort power;

    /**
     * @param components authoritative camera component index
     * @param power authoritative served-power query
     */
    public ViewscreenCameraResolver(ComponentRegistry components, HullCameraPowerPort power) {
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
    }

    /**
     * Resolves one screen's camera state.
     *
     * @param ship owning viewscreen ship
     * @param viewscreenCell local cell occupied by the screen
     * @param linkedCamera persisted component key, or zero before a first bind
     * @return link coordinate and server-authoritative signal state
     */
    public ViewscreenCameraStatus status(ShipKey ship, BlockCell viewscreenCell, long linkedCamera) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(viewscreenCell, "viewscreenCell");
        Optional<ComponentRecord> selected = selectedCamera(ship, viewscreenCell, linkedCamera);
        if (selected.isEmpty()) {
            return ViewscreenCameraStatus.noSignal();
        }
        ComponentRecord camera = selected.orElseThrow();
        return new ViewscreenCameraStatus(
                ViewscreenStateResolver.resolve(
                        Optional.of(camera), power.powered(ship, camera.key())),
                Optional.of(new ViewscreenCameraStatus.Camera(
                        camera.key().value(), camera.placement().cell())));
    }

    private Optional<ComponentRecord> selectedCamera(
            ShipKey ship, BlockCell viewscreenCell, long linkedCamera) {
        if (linkedCamera > 0L) {
            ComponentKey key = new ComponentKey(linkedCamera);
            return components.byCapability(ship, HullCameraTypes.HULL_CAMERA_CAPABILITY).stream()
                    .filter(camera -> camera.key().equals(key))
                    .findFirst();
        }
        return components.byCapability(ship, HullCameraTypes.HULL_CAMERA_CAPABILITY).stream()
                .filter(ViewscreenCameraResolver::canInitiallyBind)
                .min(java.util.Comparator.comparingLong(record -> record.key().value()));
    }

    private static boolean canInitiallyBind(ComponentRecord camera) {
        return camera.health().isIntact()
                && camera.operatingState() != ComponentOperatingState.DESTROYED
                && camera.operatingState() != ComponentOperatingState.INOPERATIVE;
    }
}
