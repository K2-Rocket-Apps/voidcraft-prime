package dev.voidcraft.model.viewscreen;

import java.util.Objects;
import java.util.Optional;

/**
 * One press on the viewer's controls: what an officer asks the ship's main viewer to do (ADR-0078 D3).
 *
 * <p>A request, never an outcome: the server applies it to the one selection it holds for the ship,
 * and every screen aboard then shows what the server holds. The same requests are the viewer console's
 * buttons, the Captain's Viewer page and the full-view hotkeys, so the vocabulary is closed and small.
 *
 * <p>The declaration order is a wire contract: a console button id is {@code BASE + ordinal()}.
 */
public enum ViewerRequest {

    /** Show the forward camera. */
    SHOW_FWD,

    /** Show the aft camera. */
    SHOW_AFT,

    /** Show the port camera. */
    SHOW_PORT,

    /** Show the starboard camera. */
    SHOW_STBD,

    /** Show the dorsal camera. */
    SHOW_UP,

    /** Show the ventral camera. */
    SHOW_DOWN,

    /** Show the chase view. */
    SHOW_CHASE,

    /** Keep the designated contact centred, as far as the camera can turn. */
    TRACK_ON,

    /** Stop tracking: the camera looks along its own axis again. */
    TRACK_OFF,

    /** One zoom step in: 1×, 2×, 4×, 8×. */
    ZOOM_IN,

    /** One zoom step out. */
    ZOOM_OUT,

    /** Back to the ship's default view: no tracking, 1×. */
    RESET;

    /**
     * The view a show request asks for.
     *
     * @return the view, empty for a request that does not change the view
     */
    public Optional<ViewerView> view() {
        return ordinal() <= SHOW_CHASE.ordinal()
                ? Optional.of(ViewerView.values()[ordinal()])
                : Optional.empty();
    }

    /**
     * The request that shows one view.
     *
     * @param view the view
     * @return the request
     */
    public static ViewerRequest show(ViewerView view) {
        Objects.requireNonNull(view, "view");
        return values()[view.ordinal()];
    }
}
