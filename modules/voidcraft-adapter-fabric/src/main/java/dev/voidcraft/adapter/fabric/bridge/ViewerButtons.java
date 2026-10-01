package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.viewscreen.ViewerRequest;
import java.util.Objects;
import java.util.Optional;

/**
 * The main viewer's controls as vanilla menu button ids (ADR-0078 D3).
 *
 * <p>A press travels as {@code ServerboundContainerButtonClickPacket}, whose button id is one signed
 * byte, so every id here is at most 127 ({@code ViewerButtonsTest} pins them). The block is
 * {@value #BASE} to {@value #BASE} + 11, clear of every role's own ids: Helm's attitude keys and
 * Tactical's fire keys stop at 104, Engineering and Science's selection keys at 107, and Tactical's
 * bank keys are negative. The ids are the same on every console, so any console page can
 * host the viewer's controls ({@code ViewerControlPanel}) and the server hands the press to the one
 * handler whichever console it came from.
 */
public final class ViewerButtons {

    /** {@code BASE + request.ordinal()} is the button for each {@link ViewerRequest}. */
    public static final int BASE = 110;

    /** The last viewer button id. */
    public static final int LAST = BASE + 11;

    private ViewerButtons() {
    }

    /**
     * The button id of one request.
     *
     * @param request the request
     * @return its id
     */
    public static int idOf(ViewerRequest request) {
        return BASE + Objects.requireNonNull(request, "request").ordinal();
    }

    /**
     * The request a button id stands for.
     *
     * @param buttonId the id a menu click carried
     * @return the request, empty for an id that is not a viewer button
     */
    public static Optional<ViewerRequest> requestOf(int buttonId) {
        int offset = buttonId - BASE;
        ViewerRequest[] requests = ViewerRequest.values();
        return offset >= 0 && offset < requests.length ? Optional.of(requests[offset]) : Optional.empty();
    }
}
