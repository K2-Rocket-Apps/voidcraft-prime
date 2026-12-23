package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.viewscreen.ViewerSector;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenFeed;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Resolves what a ship's main viewer shows exclusively from authoritative, same-ship component state
 * (ADR-0078 D1 and D4, superseding ADR-0046 D1's per-panel component link).
 *
 * <p><b>A camera belongs to the sector its authored axis points into.</b> Discovery authors a hull
 * camera's forward axis from the way its block was placed, and {@link ViewerSector#of} names the hull
 * face that axis leaves through. A sector may have several cameras; its camera is the one that shows
 * the most — live over degraded over unpowered over destroyed — the lowest key breaking a tie, so every
 * tile of every screen resolves the same camera without talking to each other. A camera destroyed in a
 * sector with a second, working one is replaced by that one: it looks the same way, so it is not an
 * unrelated picture. A sector whose only camera is destroyed reports {@code NO_SIGNAL}, and one with no
 * camera at all reports {@link ViewerSectorState#ABSENT}.
 *
 * <p><b>The default view</b> — what a ship nobody has touched shows — is the forward camera when the hull
 * has one, else the sector of the lowest-keyed working camera (which is the camera ADR-0046's first bind
 * chose, so a hand-built ship with one camera still shows it), else forward.
 *
 * <p>Only the viewscreen's own ship is searched: a key or camera of another ship is never consulted.
 * Cost is one capability-index lookup and a pass over that ship's cameras.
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
     * @param ship the ship
     * @return whether her power has been worked out since she was last loaded or moved
     */
    public boolean powerKnown(ShipKey ship) {
        return power.known(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Resolves one ship's viewer for a selection.
     *
     * @param ship the ship the screens are on
     * @param selection what the officers have asked for
     * @return the viewer's state and the camera its view is taken from
     */
    public ViewscreenFeed feed(ShipKey ship, ViewerSelection selection) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(selection, "selection");
        List<ComponentRecord> cameras = components.byCapability(ship, HullCameraTypes.HULL_CAMERA_CAPABILITY);
        ViewerSector[] sectors = ViewerSector.values();
        ViewerSectorState[] states = new ViewerSectorState[sectors.length];
        ComponentRecord[] chosen = new ComponentRecord[sectors.length];
        java.util.Arrays.fill(states, ViewerSectorState.ABSENT);
        ComponentRecord firstWorking = null;
        ComponentRecord first = null;
        for (ComponentRecord camera : cameras) {
            Optional<ViewerSector> sector = sectorOf(camera);
            if (sector.isEmpty()) {
                continue;
            }
            int index = sector.orElseThrow().ordinal();
            ViewerSectorState state = ViewerSectorState.of(signalOf(ship, camera));
            if (chosen[index] == null || state.ordinal() > states[index].ordinal()
                    || (state == states[index] && camera.key().value() < chosen[index].key().value())) {
                chosen[index] = camera;
                states[index] = state;
            }
            if (first == null || camera.key().value() < first.key().value()) {
                first = camera;
            }
            if (operable(camera) && (firstWorking == null || camera.key().value() < firstWorking.key().value())) {
                firstWorking = camera;
            }
        }
        ViewerView defaultView;
        if (states[ViewerSector.FWD.ordinal()] != ViewerSectorState.ABSENT) {
            defaultView = ViewerView.FWD;
        } else if (firstWorking != null) {
            defaultView = ViewerView.of(sectorOf(firstWorking).orElseThrow());
        } else if (first != null) {
            defaultView = ViewerView.of(sectorOf(first).orElseThrow());
        } else {
            defaultView = ViewerView.FWD;
        }
        ViewerView view = selection.effectiveView(defaultView);
        ViewerSectorState shown = view.sector()
                .map(sector -> states[sector.ordinal()])
                .orElseGet(() -> ViewerStatus.best(states));
        ViewerStatus viewer = new ViewerStatus(view, selection.view().isPresent(), selection.track(),
                selection.zoom(), shown.signal(), states);
        Optional<ViewscreenFeed.Camera> camera = view.sector()
                .map(sector -> chosen[sector.ordinal()])
                .map(record -> new ViewscreenFeed.Camera(record.key().value(), record.placement().cell(),
                        facingOf(record)));
        return new ViewscreenFeed(viewer, camera);
    }

    /**
     * The sector one camera looks into, from its authored forward axis.
     *
     * @param camera the camera
     * @return the sector, empty for a degenerate axis
     */
    public static Optional<ViewerSector> sectorOf(ComponentRecord camera) {
        return ViewerSector.of(Objects.requireNonNull(camera, "camera").placement().forward());
    }

    private static BlockFacing facingOf(ComponentRecord camera) {
        return sectorOf(camera).orElseThrow().facing();
    }

    private ViewscreenSignalState signalOf(ShipKey ship, ComponentRecord camera) {
        return ViewscreenStateResolver.resolve(Optional.of(camera), power.powered(ship, camera.key()));
    }

    private static boolean operable(ComponentRecord camera) {
        return camera.health().isIntact()
                && camera.operatingState() != ComponentOperatingState.DESTROYED
                && camera.operatingState() != ComponentOperatingState.INOPERATIVE;
    }
}
