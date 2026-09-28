package dev.voidcraft.client.viewscreen;

import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import java.util.Objects;
import java.util.Optional;

/**
 * One key on the main viewer's controls (ADR-0078 D8): a view, the tracking toggle, a zoom step or reset.
 *
 * <p>Pure: which request a key sends, whether it is enabled, whether it is lit, and its keyboard
 * shortcut are decided here from the ship's viewer status alone, so the console, the Captain's page and
 * the full view agree and the rules are tested without a client.
 */
public enum ViewerControl {

    /** Show the forward camera. Key 1. */
    FWD,

    /** Show the aft camera. Key 2. */
    AFT,

    /** Show the port camera. Key 3. */
    PORT,

    /** Show the starboard camera. Key 4. */
    STBD,

    /** Show the dorsal camera. Key 5. */
    UP,

    /** Show the ventral camera. Key 6. */
    DOWN,

    /** Show the chase view. Key C. */
    CHASE,

    /** Track the designated contact, or stop. Key T. */
    TRACK,

    /** Zoom out one step. Key minus. */
    ZOOM_OUT,

    /** Zoom in one step. Key plus. */
    ZOOM_IN,

    /** Back to the ship's default view. Key R. */
    RESET;

    /**
     * The view this key shows.
     *
     * @return the view, empty for a key that does not change the view
     */
    public Optional<ViewerView> view() {
        return ordinal() <= CHASE.ordinal() ? Optional.of(ViewerView.values()[ordinal()]) : Optional.empty();
    }

    /**
     * The request a press sends.
     *
     * @param status the ship's viewer, or empty when none has arrived
     * @return the request
     */
    public ViewerRequest request(Optional<ViewerStatus> status) {
        Objects.requireNonNull(status, "status");
        return switch (this) {
            case FWD, AFT, PORT, STBD, UP, DOWN, CHASE -> ViewerRequest.show(view().orElseThrow());
            case TRACK -> status.map(ViewerStatus::track).orElse(false) ? ViewerRequest.TRACK_OFF
                    : ViewerRequest.TRACK_ON;
            case ZOOM_OUT -> ViewerRequest.ZOOM_OUT;
            case ZOOM_IN -> ViewerRequest.ZOOM_IN;
            case RESET -> ViewerRequest.RESET;
        };
    }

    /**
     * What a view key's camera can show: a sector's by its own cameras, the chase view's by any camera.
     *
     * @param status the ship's viewer
     * @return the state, empty for a key that is not a view
     */
    public Optional<ViewerSectorState> state(ViewerStatus status) {
        Objects.requireNonNull(status, "status");
        return view().map(status::stateOf);
    }

    /**
     * Whether the key can be pressed. A view whose cameras cannot show a picture is disabled, as is a zoom
     * step at its end; nothing is enabled before the viewer's status has arrived.
     *
     * @param status the ship's viewer, or empty
     * @return true when pressable
     */
    public boolean enabled(Optional<ViewerStatus> status) {
        Objects.requireNonNull(status, "status");
        if (status.isEmpty()) {
            return false;
        }
        ViewerStatus viewer = status.orElseThrow();
        return switch (this) {
            case FWD, AFT, PORT, STBD, UP, DOWN, CHASE -> state(viewer).orElseThrow().selectable();
            case TRACK, RESET -> true;
            case ZOOM_OUT -> viewer.zoom() > 1;
            case ZOOM_IN -> viewer.zoom() < 8;
        };
    }

    /**
     * Whether the key is lit: the view the screens show now, or tracking while it is on.
     *
     * @param status the ship's viewer, or empty
     * @return true when lit
     */
    public boolean active(Optional<ViewerStatus> status) {
        Objects.requireNonNull(status, "status");
        return status.map(viewer -> switch (this) {
            case TRACK -> viewer.track();
            case ZOOM_OUT, ZOOM_IN, RESET -> false;
            default -> view().orElseThrow() == viewer.view();
        }).orElse(false);
    }

    /**
     * The shortcut's label, as the key shows it.
     *
     * @return a short label: {@code 1} to {@code 6}, {@code C}, {@code T}, {@code -}, {@code +}, {@code R}
     */
    public String shortcut() {
        return switch (this) {
            case FWD -> "1";
            case AFT -> "2";
            case PORT -> "3";
            case STBD -> "4";
            case UP -> "5";
            case DOWN -> "6";
            case CHASE -> "C";
            case TRACK -> "T";
            case ZOOM_OUT -> "-";
            case ZOOM_IN -> "+";
            case RESET -> "R";
        };
    }

    /**
     * The key a typed character presses.
     *
     * @param character the character typed
     * @return the key, empty for a character that is not a shortcut
     */
    public static Optional<ViewerControl> ofShortcut(char character) {
        char upper = Character.toUpperCase(character);
        if (upper == '=') {
            return Optional.of(ZOOM_IN);
        }
        if (upper == '_') {
            return Optional.of(ZOOM_OUT);
        }
        for (ViewerControl control : values()) {
            if (control.shortcut().charAt(0) == upper) {
                return Optional.of(control);
            }
        }
        return Optional.empty();
    }

    /**
     * The label's key.
     *
     * @return the translation key
     */
    public String labelKey() {
        return ViewerKeys.BUTTON_PREFIX + name().toLowerCase(java.util.Locale.ROOT);
    }
}
