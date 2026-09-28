package dev.voidcraft.client.viewscreen;

import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerView;
import java.util.Locale;
import java.util.Objects;

/** The translation keys the main viewer's header, controls and full view use (ADR-0078). */
public final class ViewerKeys {

    /** A view's camera name in the header: {@code FWD CAM}, {@code CHASE}. */
    public static final String CAMERA_PREFIX = "voidcraft.viewer.camera.";

    /** A control's label: {@code FWD}, {@code TRACK TARGET}, {@code ZOOM +}. */
    public static final String BUTTON_PREFIX = "voidcraft.viewer.button.";

    /** Why a view's control is disabled, or that it is live. */
    public static final String STATE_PREFIX = "voidcraft.viewer.state.";

    /** The header's left half: camera, zoom and mode. */
    public static final String HEADER = "voidcraft.viewer.header";

    /** The zoom in the header. */
    public static final String ZOOM = "voidcraft.viewer.zoom";

    /** Tracking, with the designated contact inside the camera's reach. */
    public static final String TRACK = "voidcraft.viewer.track";

    /** Tracking, with the designated contact beyond the camera's reach: another view sees it. */
    public static final String TRACK_OUT_OF_ARC = "voidcraft.viewer.track.arc";

    /** Tracking, with nothing designated to track. */
    public static final String TRACK_NO_TARGET = "voidcraft.viewer.track.none";

    /** {@link #TRACK_OUT_OF_ARC}, shortened for a header with little room. */
    public static final String TRACK_OUT_OF_ARC_SHORT = "voidcraft.viewer.track.arc.short";

    /** {@link #TRACK_NO_TARGET}, shortened for a header with little room. */
    public static final String TRACK_NO_TARGET_SHORT = "voidcraft.viewer.track.none.short";

    /** The header's right half when the Tactical seat is manned. */
    public static final String TACTICAL_MANNED = "voidcraft.viewer.tactical.manned";

    /** The header's right half when nobody is seated at Tactical. */
    public static final String TACTICAL_UNMANNED = "voidcraft.viewer.tactical.unmanned";

    /** The header's right half before the picture has arrived. */
    public static final String TACTICAL_UNKNOWN = "voidcraft.viewer.tactical.unknown";

    /** Nothing in the header's middle. */
    public static final String EMPTY = "voidcraft.viewer.empty";

    /** The console's title line: what the screens show, and whether an officer chose it. */
    public static final String SHOWING = "voidcraft.viewer.showing";

    /** Said after a view nobody chose: it is the ship's default. */
    public static final String DEFAULT = "voidcraft.viewer.default";

    /** The keyboard's summary on the console and in its full view. */
    public static final String HOTKEYS = "voidcraft.viewer.hotkeys";

    /** The full view's own toggle. */
    public static final String FULL_VIEW = "voidcraft.viewer.full";

    /** The full view's way back to the controls. */
    public static final String CONTROLS = "voidcraft.viewer.controls";

    /** The preview's placeholder while no image of the view is being rendered here. */
    public static final String NO_PREVIEW = "voidcraft.viewer.no_preview";

    /** The console's line when it is not bound to a ship. */
    public static final String NO_SHIP = "voidcraft.viewer.no_ship";

    /** The full-screen view's hint: the view is changed at a console. */
    public static final String CHANGE_AT_CONSOLE = "voidcraft.viewer.change_at_console";

    /** The console's title. */
    public static final String TITLE = "screen.voidcraft.viewscreen_console.title";

    /** The Captain's Viewer page tab. */
    public static final String CAPTAIN_TAB = "voidcraft.viewer.captain_tab";

    private ViewerKeys() {
    }

    /**
     * @param view a view
     * @return its camera name's key
     */
    public static String cameraKey(ViewerView view) {
        return CAMERA_PREFIX + Objects.requireNonNull(view, "view").name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param request a control
     * @return its label's key
     */
    public static String buttonKey(ViewerRequest request) {
        return BUTTON_PREFIX + Objects.requireNonNull(request, "request").name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param state a sector's state
     * @return the key naming it
     */
    public static String stateKey(ViewerSectorState state) {
        return STATE_PREFIX + Objects.requireNonNull(state, "state").name().toLowerCase(Locale.ROOT);
    }
}
