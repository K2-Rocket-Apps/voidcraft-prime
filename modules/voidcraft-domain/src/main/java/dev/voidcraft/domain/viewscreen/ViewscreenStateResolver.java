package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Objects;
import java.util.Optional;

/** Resolves the one signal state a viewscreen may publish from committed server state. */
public final class ViewscreenStateResolver {

    private ViewscreenStateResolver() {
    }

    /**
     * Resolves a linked camera's presentation state.
     *
     * <p>An absent, destroyed, or inoperative component is never replaced with another camera by
     * this resolver: a broken link must visibly fail as {@link ViewscreenSignalState#NO_SIGNAL}.
     * Power takes precedence over degraded presentation because a camera that receives no watts
     * cannot provide even a damaged image.
     *
     * @param camera selected camera resolved on the server, if it still exists
     * @param powered whether the most recent authoritative allocation served it
     * @return the state a client may format
     */
    public static ViewscreenSignalState resolve(Optional<ComponentRecord> camera, boolean powered) {
        Objects.requireNonNull(camera, "camera");
        if (camera.isEmpty() || !operable(camera.orElseThrow())) {
            return ViewscreenSignalState.NO_SIGNAL;
        }
        if (!powered) {
            return ViewscreenSignalState.UNPOWERED;
        }
        return healthPermille(camera.orElseThrow()) < HullCameraTypes.TUNING.degradedBelowPermille()
                ? ViewscreenSignalState.DEGRADED
                : ViewscreenSignalState.LIVE;
    }

    private static boolean operable(ComponentRecord camera) {
        return camera.operatingState() != ComponentOperatingState.DESTROYED
                && camera.operatingState() != ComponentOperatingState.INOPERATIVE
                && camera.health().isIntact();
    }

    private static int healthPermille(ComponentRecord camera) {
        return (int) ((long) camera.health().current() * 1000L / camera.health().maximum());
    }
}
